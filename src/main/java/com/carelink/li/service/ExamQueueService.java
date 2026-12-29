package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamLine.*;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.entity.ExamQueue;
import com.carelink.li.mapper.*;
import com.carelink.li.mapper.ExamLineMapper.Device;
import com.carelink.li.mapper.ExamLineMapper.Staff;
import com.carelink.li.mapper.ExamLineMapper.Operator;
import com.carelink.li.port.ExamWorkstationClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

import static com.carelink.li.dto.ExamLine.id;

@Service
public class ExamQueueService {
    private final ExamLineMapper line;
    private final ExamTaskLockMapper locks;
    private final ExamExecutionMapper executions;
    private final ExamQueueMapper queues;
    private final ExamWorkstationClient client;
    private final IdempotencyService replay;
    private final TransactionTemplate tx;
    public ExamQueueService(ExamLineMapper line, ExamTaskLockMapper locks, ExamExecutionMapper executions,
                            ExamQueueMapper queues, ExamWorkstationClient client,
                            IdempotencyService replay, PlatformTransactionManager manager) {
        this.line = line;
        this.locks = locks;
        this.executions = executions;
        this.queues = queues;
        this.client = client;
        this.replay = replay;
        this.tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public Ticket enqueue(String auth, String key, Enqueue body) {
        long request = id(body.examRequestId());
        long registration = id(body.registrationId());
        var staff = ExamDispatchScope.resolve(request, () -> operator(auth, key));
        var initial = read(request, staff);
        if (registration != initial.getRegistrationId()) throw new BizException(ErrorCode.FORBIDDEN);
        // 换键重试时不可因沈组已转 ASSIGNED 而重新排号。
        Instant signed = "PAID".equals(initial.getExamState()) ? client.checkIn(request, registration) : null;
        return write(staff, "LI-WS-01", key, body, () -> {
            var task = locked(request, staff);
            if (task.getRegistrationId() != registration) throw new BizException(ErrorCode.FORBIDDEN);
            var existing = locks.queue(request);
            if (existing != null) return ticket(task, existing);
            if (signed == null || !"PAID".equals(task.getExamState()) || task.getEquipmentId() != null) {
                throw conflict("任务不能入队");
            }
            // 按上海时区的签到日和项目编号，传入 UTC 时间边界，不依赖数据库会话日期。
            var q = new ExamQueue();
            q.setExamRequestId(request);
            q.setRegistrationId(registration);
            q.setPatientId(task.getPatientId());
            q.setExamType(task.getExamType());
            q.setCheckInTime(signed);
            var day = signed.atZone(java.time.ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.DAYS);
            q.setQueueNumber(line.nextNumber(task.getMedicalTechnologyId(), day.toInstant(), day.plusDays(1).toInstant()));
            q.setQueueState("WAITING");
            changed(line.checkIn(request));
            changed(queues.insert(q));
            return ticket(task, q);
        });
    }

    public Ticket call(String auth, String key, Call body) {
        long equipment = id(body.equipmentId());
        var staff = operator(auth, key);
        if (staff.doctorId() != id(body.doctorId())) throw new BizException(ErrorCode.FORBIDDEN);
        return write(staff, "LI-WS-03", key, body, () -> {
            var device = line.lockDevice(equipment);
            if (device == null || device.doctorId() != staff.doctorId()
                    || device.departmentId() != staff.departmentId()) throw new BizException(ErrorCode.FORBIDDEN);
            if (!"IDLE".equals(device.state()) || line.occupied(equipment) != 0) {
                throw conflict("仪器未空闲或已有叫号任务");
            }
            var request = line.next(equipment);
            if (request == null) throw conflict("暂无可叫号患者，已在其他仪器叫号或检查的患者保留原队列");
            var task = locked(request, staff);
            var q = waiting(task);
            if (!"ASSIGNED".equals(task.getExamState()) || !Long.valueOf(equipment).equals(q.getEquipmentId())) {
                throw conflict("队首分项的分诊状态与队列不一致，请核对原任务");
            }
            if (line.acknowledged(syncKey(request)) == 0) {
                throw conflict("队首分诊回写尚未确认，请先核对原请求并按原键重试分诊");
            }
            if (!line.lockCandidates(task.getMedicalTechnologyId()).contains(device)) {
                throw conflict("队首项目与当前仪器或值守人员不再匹配，请核对设备状态");
            }
            changed(line.call(request, equipment, staff.doctorId()));
            q.setQueueState("CALLING");
            return ticket(task, q);
        });
    }

    public Staff viewer(String auth) {
        return operator(auth, "read");
    }

    Staff operator(String auth, String key) {
        if (key == null || key.isBlank() || key.length() > 64) throw new BizException(ErrorCode.INVALID);
        var staff = line.staff(client.operator(auth));
        if (staff == null) throw new BizException(ErrorCode.FORBIDDEN);
        client.qualify(staff);
        return staff;
    }

    Ticket write(Operator staff, String action, String key, Object body, Supplier<Ticket> work) {
        return tx.execute(status -> {
            // 同科室短事务串行，外部 HTTP 在事务外完成。撤销与工作站均先锁执行行再锁队列。
            // 叫号同样先锁公共目录行，再查候选，避免不同科室同时选中同一患者。
            // 仅保护本地短事务，不在此锁内进行远程分诊。
            if (("LI-WS-01".equals(action) || "LI-WS-03".equals(action)) && line.lockNumberSource() == null) throw conflict("无检查项目");
            if (line.lockDepartment(staff.departmentId()) == null) throw conflict("科室无检查项目");
            if (!staff.authorized(line)) throw new BizException(ErrorCode.FORBIDDEN);
            return replay.execute(staff.caller(), action, key, body, Ticket.class, work);
        });
    }

    ExamExecution read(long request, Operator staff) {
        return verify(request, staff, executions.selectOne(Wrappers.<ExamExecution>lambdaQuery()
                .eq(ExamExecution::getExamRequestId, request)));
    }

    ExamExecution locked(long request, Operator staff) {
        return verify(request, staff, locks.execution(request));
    }

    private ExamExecution verify(long request, Operator staff, ExamExecution task) {
        if (task == null) throw new BizException(ErrorCode.NOT_FOUND);
        if (!Objects.equals(line.department(request), staff.departmentId())) throw new BizException(ErrorCode.FORBIDDEN);
        if (!"PAID".equals(task.getPayStatus()) || !Boolean.FALSE.equals(task.getCancelled())
                || !Set.of("PAID","CHECKED_IN","ASSIGNED").contains(task.getExamState())) {
            throw conflict("任务已撤销、未支付或已开始执行");
        }
        return task;
    }

    private ExamQueue waiting(ExamExecution task) {
        var q = locks.queue(task.getExamRequestId());
        if (q == null || !"WAITING".equals(q.getQueueState())
                || !Objects.equals(task.getEquipmentId(), q.getEquipmentId())
                || !Objects.equals(task.getRegistrationId(), q.getRegistrationId())
                || !Objects.equals(task.getPatientId(), q.getPatientId())) throw conflict("候检状态或归属不符");
        return q;
    }

    private Ticket ticket(ExamExecution task, ExamQueue q) {
        if ("CANCELLED".equals(q.getQueueState())) throw conflict("队列已撤销");
        return new Ticket(q.getExamRequestId().toString(), q.getQueueNumber(), q.getQueueState(),
                q.getEquipmentId() == null ? null : q.getEquipmentId().toString(), task.getAssignReason());
    }

    private String syncKey(long request) {
        return ExamLineMapper.syncKey(request, line.revision(Long.toString(request)));
    }

    private void changed(int count) {
        if (count != 1) throw conflict("任务状态已改变");
    }

    private BizException conflict(String message) {
        return new BizException(ErrorCode.CONFLICT, message);
    }
}
