package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.carelink.li.common.*;
import com.carelink.li.dto.ExamLine.*;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.mapper.*;
import com.carelink.li.mapper.ExamLineMapper.Staff;
import com.carelink.li.mapper.ExamLineMapper.Operator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

import static com.carelink.li.dto.ExamLine.id;

@Service
public class ExamStationService {
    public enum Event { REPAIR, RESTORE, LEAVE, RETURN }
    public enum View { WAITING, CURRENT, HISTORY }
    public record Outcome(String examRequestId, String examOrderId, String status, String reason, String equipmentId) {}
    public record Change(String equipmentId, Event event) {}
    public record Batch(List<Outcome> tasks, boolean manualIntervention) {}

    private final ExamQueueService queue;
    private final ExamAssignService assignment;
    private final ExamLineMapper line;
    private final ExamStationMapper station;
    private final ExamTaskLockMapper locks;
    private final MedicalTechnologyService catalog;
    private final IdempotencyService replay;
    private final TransactionTemplate tx;

    public ExamStationService(ExamQueueService queue, ExamLineMapper line, ExamStationMapper station,
            ExamTaskLockMapper locks, MedicalTechnologyService catalog, IdempotencyService replay,
            PlatformTransactionManager manager, ExamAssignService assignment) {
        this.assignment = assignment;
        this.queue = queue;
        this.line = line;
        this.station = station;
        this.locks = locks;
        this.catalog = catalog;
        this.replay = replay;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public List<ExamStationMapper.Machine> machines(String auth) {
        var staff = queue.operator(auth, "read");
        return station.machines(staff.doctorId(), staff.departmentId());
    }

    public List<ExamStationMapper.Entry> entries(String auth, View view, String equipment, int page, int size) {
        if (view == null || page < 1 || size < 1 || size > 100) throw new BizException(ErrorCode.INVALID);
        var staff = queue.operator(auth, "read");
        return station.entries(staff.doctorId(), staff.departmentId(), equipment == null ? null : id(equipment),
                view.name(), size, (page - 1L) * size);
    }

    public List<ExamStationMapper.Pending> pending(String auth) {
        return station.pending(queue.operator(auth, "read").departmentId());
    }

    public Outcome arrival(String auth, String key, Enqueue body) {
        long request = id(body.examRequestId());
        var staff = ExamDispatchScope.resolve(request, () -> queue.operator(auth, key));
        queue.enqueue(auth, key, body);
        var task = queue.read(request, staff);
        String version = line.revision(body.examRequestId());
        if (version != null && version.startsWith("H")) throw conflict("原任务待撤销核实");
        if (task.getEquipmentId() == null && line.candidates(task.getMedicalTechnologyId()).isEmpty()) {
            return hold(request, staff, null);
        }
        var ticket = assignment.assign(replay.hash(List.of("arrival", staff.identity(), key)), new ExamAssignRequest(body.examRequestId()));
        return new Outcome(body.examRequestId(), task.getExamOrderId().toString(), "ASSIGNED", null, ticket.equipmentId());
    }

    public Ticket respond(String auth, String key, String requestId, boolean skip) {
        var staff = queue.operator(auth, key);
        long request = id(requestId);
        return queue.write(staff, skip ? "EXAM-SKIP" : "EXAM-RECALL", key, requestId, () -> {
            var task = queue.locked(request, staff);
            var q = locks.queue(request);
            if (!"ASSIGNED".equals(task.getExamState()) || q == null || !"CALLING".equals(q.getQueueState())
                    || !Objects.equals(q.getCallerDoctorId(), staff.doctorId())
                    || !Objects.equals(task.getEquipmentId(), q.getEquipmentId()) || q.getEquipmentId() == null
                    || !Objects.equals(task.getPatientId(), q.getPatientId())
                    || !Objects.equals(task.getRegistrationId(), q.getRegistrationId())) throw conflict("非本人叫号任务");
            var device = line.lockDevice(q.getEquipmentId());
            if (device == null || device.doctorId() != staff.doctorId() || !"IDLE".equals(device.state())
                    || !line.lockCandidates(task.getMedicalTechnologyId()).contains(device)
                    || line.acknowledged(ExamLineMapper.syncKey(request, line.revision(requestId))) == 0)
                throw conflict("设备不可用或分配尚未确认");
            if (!skip && line.busyElsewhere(task.getPatientId(), request) != 0)
                throw conflict("该患者在其他仪器叫号或检查中");
            changed(station.respond(request, staff.doctorId(), skip));
            return new Ticket(requestId, q.getQueueNumber(), skip ? "WAITING" : "CALLING",
                    q.getEquipmentId().toString(), task.getAssignReason());
        });
    }

    // 先提交设备状态，避免远端超时使报修失效。重放原键只重试尚未迁出的任务。
    public Batch change(String auth, String key, Change body) {
        var staff = queue.operator(auth, key);
        long equipment = id(body.equipmentId());
        if (body.event() == null) throw new BizException(ErrorCode.INVALID);
        boolean down = body.event() == Event.REPAIR || body.event() == Event.LEAVE;
        boolean active = Boolean.TRUE.equals(tx.execute(status -> {
            lockDepartment(staff);
            if (!Objects.equals(station.owned(equipment, staff.doctorId(), staff.departmentId()), equipment))
                throw new BizException(ErrorCode.FORBIDDEN);
            return replay.execute("EXAM:" + staff.doctorId(), "EQUIPMENT", key, body, Boolean.class, () -> {
                boolean serving = station.serving(equipment) > 0;
                if (serving && body.event() != Event.REPAIR) throw conflict("检查中，请先人工处理");
                station.event(equipment, body.event().name());
                return serving;
            });
        }));
        var results = new ArrayList<Outcome>();
        if (down) {
            for (long request : station.affected(equipment)) {
                try {
                    results.add(move(request, equipment, staff, key));
                } catch (BizException e) {
                    results.add(new Outcome(Long.toString(request), null, "RETRY", e.getMessage(), null));
                }
            }
        }
        return new Batch(results, active);
    }

    private Outcome move(long request, long old, Staff staff, String key) {
        var initial = queue.read(request, staff);
        var candidates = line.candidates(initial.getMedicalTechnologyId());
        if (candidates.isEmpty()) return hold(request, staff, old);
        return tx.execute(status -> {
            lockDepartment(staff);
            var task = queue.locked(request, staff);
            var q = locks.queue(request);
            validateMove(task, q, old);
            if (line.lockCandidates(task.getMedicalTechnologyId()).stream().anyMatch(d -> d.equipmentId() == old))
                throw conflict("原仪器已恢复，请刷新");
            // 在同一事务中恢复待分配状态，由唯一 LI-WS-02 实现重新分配并回写。
            // 失败时回滚旧队列位置，不改变原签到时间或排号。
            changed(station.resetTask(request));
            changed(station.resetQueue(request));
            long version = IdWorker.getId();
            String requestId = Long.toString(request);
            station.revision(version, requestId, Long.toString(version));
            var result = assignment.assign(replay.hash(List.of("move",staff.doctorId(),old,key,request)),
                    new ExamAssignRequest(requestId));
            return new Outcome(requestId, task.getExamOrderId().toString(), "REASSIGNED", null, result.equipmentId());
        });
    }

    // 李组只能提出撤销需求。由沈组核验完整总单并调用 LI-EXAM-05，不能在此宣称退款。
    private Outcome hold(long request, Operator staff, Long old) {
        return tx.execute(status -> {
            lockDepartment(staff);
            var task = queue.locked(request, staff);
            var q = locks.queue(request);
            validateMove(task, q, old);
            if (!line.lockCandidates(task.getMedicalTechnologyId()).isEmpty()) throw conflict("设备已恢复，请重试");
            var reason = catalog.get(task.getMedicalTechnologyId()).unavailableReason();
            if (reason == null) throw conflict("可用状态已变化，请重试");
            long version = IdWorker.getId();
            station.revision(version, Long.toString(request), "H:" + reason.name());
            var state = station.started(task.getExamOrderId()) > 0 ? "MANUAL_REVIEW" : "REQUEST_CANCEL";
            return new Outcome(Long.toString(request), task.getExamOrderId().toString(), state, reason.name(), null);
        });
    }

    private void validateMove(com.carelink.li.entity.ExamExecution task, com.carelink.li.entity.ExamQueue q, Long old) {
        String version = line.revision(task.getExamRequestId().toString());
        if (version != null && version.startsWith("H")) throw conflict("待核实撤销，禁止重派");
        if (q == null || !Objects.equals(task.getEquipmentId(), old) || !Objects.equals(q.getEquipmentId(), old)
                || !Objects.equals(task.getRegistrationId(), q.getRegistrationId())
                || !Objects.equals(task.getPatientId(), q.getPatientId())
                || !Set.of("CALLING","WAITING").contains(q.getQueueState())
                || !(old == null ? "CHECKED_IN" : "ASSIGNED").equals(task.getExamState()))
            throw conflict("任务已变化，请刷新");
    }

    private void lockDepartment(Operator staff) {
        if (line.lockDepartment(staff.departmentId()) == null || !staff.authorized(line))
            throw new BizException(ErrorCode.FORBIDDEN);
    }

    private static void changed(int count) {
        if (count != 1) throw conflict("任务状态已改变");
    }

    private static BizException conflict(String message) {
        return new BizException(ErrorCode.CONFLICT, message);
    }
}
