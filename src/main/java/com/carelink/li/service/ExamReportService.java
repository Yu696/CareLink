package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamReport.*;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.entity.ExamQueue;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.mapper.ExamLineMapper.Staff;
import com.carelink.li.mapper.ExamReportMapper;
import com.carelink.li.mapper.ExamTaskLockMapper;
import com.carelink.li.port.ExamReportClient;
import com.carelink.li.port.ExamWorkstationClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import static com.carelink.li.dto.ExamLine.id;

@Service
public class ExamReportService {
    private final ExamReportMapper reports;
    private final ExamTaskLockMapper locks;
    private final ExamLineMapper line;
    private final ExamWorkstationClient workstation;
    private final ExamReportClient client;
    private final IdempotencyService replay;
    private final TransactionTemplate tx;
    private final ExamOperationLocks<Long> tasks = new ExamOperationLocks<>();
    private final ExamOperationLocks<String> uploads = new ExamOperationLocks<>();

    public ExamReportService(ExamReportMapper reports, ExamTaskLockMapper locks, ExamLineMapper line,
                             ExamWorkstationClient workstation, ExamReportClient client,
                             IdempotencyService replay, PlatformTransactionManager manager) {
        this.reports = reports;
        this.locks = locks;
        this.line = line;
        this.workstation = workstation;
        this.client = client;
        this.replay = replay;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 组内工作站操作。叫号不等于已经开始执行。 */
    public void start(String auth, String key, String examRequestId) {
        long request = id(examRequestId);
        tasks.run(request, () -> {
            startOnce(auth, key, request);
            return null;
        });
    }

    private void startOnce(String auth, String key, long request) {
        var staff = operator(auth, key);
        tx.executeWithoutResult(status -> {
            var task = lock(request, staff);
            replay.execute(caller(staff), "EXAM-START", key, Long.toString(request), Boolean.class, () -> {
                if ("EXECUTING".equals(task.getExamState())) return true;
                if (!"ASSIGNED".equals(task.getExamState()) || line.acknowledged(ExamLineMapper.syncKey(request, line.revision(Long.toString(request)))) == 0) {
                    throw conflict("任务尚未完成分诊");
                }
                var device = line.lockDevice(task.getEquipmentId());
                if (device == null || !"IDLE".equals(device.state()) || device.doctorId() != staff.doctorId()
                        || !line.lockCandidates(task.getMedicalTechnologyId()).contains(device)) {
                    throw conflict("仪器已不可用或值守人员变更");
                }
                if (line.busyElsewhere(task.getPatientId(), request) != 0)
                    throw conflict("该患者在其他仪器叫号或检查中");
                changed(reports.start(request, staff.doctorId()));
                changed(reports.serve(request));
                changed(reports.occupy(device.equipmentId()));
                return true;
            });
        });
        sync(request, "EXECUTING");
    }

    /** COM-12 的业务归属由已核验的执行任务决定，客户端不能指定其他业务类型。 */
    public String upload(String auth, String key, String examRequestId, byte[] content) {
        long request = id(examRequestId);
        if (content == null || content.length == 0) throw new BizException(ErrorCode.INVALID);
        byte[] bytes = content.clone();
        return tasks.run(request, () -> {
            var staff = operator(auth, key);
            String remoteKey = replay.hash(List.of("REPORT", caller(staff), key));
            return uploads.run(remoteKey, () -> {
                tx.executeWithoutResult(status -> requireExecuting(lock(request, staff)));
                return replay.execute(caller(staff), "EXAM-REPORT-UPLOAD", key,
                        List.of(examRequestId, replay.hash(bytes)), String.class,
                        () -> client.upload(request, bytes, remoteKey));
            });
        });
    }

    public View submit(String auth, String key, Submit body) {
        body.validate();
        long request = id(body.examRequestId());
        return tasks.run(request, () -> submitOnce(auth, key, body, request));
    }

    private View submitOnce(String auth, String key, Submit body, long request) {
        var staff = operator(auth, key);
        if (staff.doctorId() != id(body.executorDoctorId())) throw new BizException(ErrorCode.FORBIDDEN);
        var initial = tx.execute(status -> lock(request, staff));
        if (!"DONE".equals(initial.getExamState())) {
            requireExecuting(initial);
            client.checkFile(request, body.resultFileId());
        }
        // 文件 HTTP 调用结束后，在同一个本地事务内重验并完成任务、队列、设备。
        tx.executeWithoutResult(status -> {
            var task = lock(request, staff);
            replay.execute(caller(staff), "LI-WS-04", key, body, Boolean.class, () -> {
                if ("DONE".equals(task.getExamState())) {
                    if (!body.examResult().equals(task.getExamResult())
                            || !Long.valueOf(body.resultFileId()).equals(task.getResultFileId())) {
                        throw conflict("已完成的报告不允许覆盖");
                    }
                    return true;
                }
                requireExecuting(task);
                var time = Instant.now().truncatedTo(ChronoUnit.MILLIS);
                changed(reports.finish(request, staff.doctorId(), body.examResult(), id(body.resultFileId()), time));
                changed(reports.complete(request, time));
                // 维修状态优先，不能用完成事件把维修中的设备改回空闲。
                reports.release(task.getEquipmentId());
                return true;
            });
        });
        return View.of(sync(request, "DONE"));
    }

    private ExamExecution sync(long request, String state) {
        var row = reports.find(request);
        if (row == null || !state.equals(row.getExamState())) throw conflict("执行状态已变化");
        String key = state + "-" + request;
        var payload = ExamReportClient.payload(row);
        replay.execute("LI-EXAM", "SH-EXAM-05-" + state, key, payload, Boolean.class, () -> {
            client.sync(request, payload, key);
            return true;
        });
        return row;
    }

    private void requireExecuting(ExamExecution row) {
        if (!"EXECUTING".equals(row.getExamState())
                || reports.started("EXECUTING-" + row.getExamRequestId()) == 0) {
            throw conflict("尚未开始执行或沈组尚未确认执行状态");
        }
    }

    private Staff operator(String auth, String key) {
        if (key == null || key.isBlank() || key.length() > 64) throw new BizException(ErrorCode.INVALID);
        var staff = line.staff(workstation.operator(auth));
        if (staff == null) throw new BizException(ErrorCode.FORBIDDEN);
        workstation.qualify(staff);
        return staff;
    }

    private ExamExecution lock(long request, Staff staff) {
        if (line.lockDepartment(staff.departmentId()) == null || !staff.equals(line.lockStaff(staff.doctorId()))) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        var row = locks.execution(request);
        if (row == null) throw new BizException(ErrorCode.NOT_FOUND);
        if (!Objects.equals(line.department(request), staff.departmentId())) throw new BizException(ErrorCode.FORBIDDEN);
        verify(row, locks.queue(request), staff.doctorId());
        return row;
    }

    static void verify(ExamExecution row, ExamQueue q, long doctor) {
        if (q == null || !Boolean.FALSE.equals(row.getCancelled()) || !"PAID".equals(row.getPayStatus())
                || row.getEquipmentId() == null || !row.getEquipmentId().equals(q.getEquipmentId())
                || !row.getRegistrationId().equals(q.getRegistrationId()) || !row.getPatientId().equals(q.getPatientId())
                || !row.getExamRequestId().equals(q.getExamRequestId()) || !row.getExamType().equals(q.getExamType())) {
            throw conflict("任务已撤销或队列不匹配");
        }
        String expected = switch (row.getExamState()) {
            case "ASSIGNED" -> "CALLING";
            case "EXECUTING" -> "SERVING";
            case "DONE" -> "DONE";
            default -> throw conflict("当前任务不可执行");
        };
        if (!expected.equals(q.getQueueState())) throw conflict("队列状态不允许该操作");
        if (!Objects.equals(q.getCallerDoctorId(), doctor)
                || (!"ASSIGNED".equals(row.getExamState()) && !Objects.equals(row.getExecutorDoctorId(), doctor))) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
    }

    public View result(ReadScope scope, long request) {
        var row = reports.find(request);
        if (row == null || scope.patientId() != row.getPatientId() || scope.registrationId() != row.getRegistrationId()) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return View.of(row);
    }

    public List<View> list(ReadScope scope, long registration, String type) {
        if (registration != scope.registrationId()) throw new BizException(ErrorCode.FORBIDDEN);
        return reports.list(registration, scope.patientId(), type).stream().map(View::of).toList();
    }

    private static String caller(Staff staff) {
        return "EXAM:" + staff.doctorId();
    }

    private static void changed(int count) {
        if (count != 1) throw conflict("执行状态已改变");
    }

    private static BizException conflict(String message) {
        return new BizException(ErrorCode.CONFLICT, message);
    }
}
