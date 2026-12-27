package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamTask.*;
import com.carelink.li.entity.ExamExecution;
import com.carelink.li.entity.ExamQueue;
import com.carelink.li.mapper.ExamExecutionMapper;
import com.carelink.li.mapper.ExamTaskLockMapper;
import com.carelink.li.mapper.ExamTaskLockMapper.Guard;
import com.carelink.li.mapper.MedicalTechnologyMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class ExamExecutionService {
    private final ExamExecutionMapper executions;
    private final MedicalTechnologyMapper catalog;
    private final ExamTaskLockMapper locks;
    private final IdempotencyService idempotency;

    public ExamExecutionService(ExamExecutionMapper executions, MedicalTechnologyMapper catalog,
                                ExamTaskLockMapper locks, IdempotencyService idempotency) {
        this.executions = executions;
        this.catalog = catalog;
        this.locks = locks;
        this.idempotency = idempotency;
    }

    public Accepted receive(String key, Receive body) {
        body.validate();
        return idempotency.execute("SHEN", "LI-EXAM-01", key, body, Accepted.class, () -> accept(body));
    }

    private Accepted accept(Receive body) {
        if (!"PAID".equals(body.payStatus())) {
            throw new BizException(ErrorCode.UNPROCESSABLE, "仅接收沈组已确认支付的检查任务");
        }
        var ids = body.items().stream().map(Item::examRequestId).toList();
        var order = lockOrder(body.examOrderId(), ids);
        if (order.guards().stream().anyMatch(Guard::stopped)
                || order.rows().values().stream().anyMatch(ExamExecutionService::cancelled)) {
            throw conflict("检查任务已停止，禁止再次接收");
        }
        for (var row : order.rows().values()) {
            if (!sameOrder(row, body)) throw conflict("检查总单快照不一致");
        }
        for (Item item : body.items()) {
            var previous = order.rows().get(item.examRequestId());
            if (previous != null) {
                if (!sameItem(previous, item)) throw conflict("检查分项快照不一致");
                continue;
            }
            var tech = catalog.selectById(Long.valueOf(item.medicalTechnologyId()));
            if (tech == null) throw new BizException(ErrorCode.NOT_FOUND, "检查项目不存在");
            if (!item.examType().equals(tech.getTechType())) throw conflict("检查项目类型不匹配");
            // 使用开单时的名称及价格快照，不按现价重新计费。
            if (executions.insert(snapshot(body, item)) != 1) throw conflict("接收执行任务失败");
        }
        return new Accepted(body.examOrderId(), ids);
    }

    private record Cancellation(String examOrderId, Cancel body) {}

    public Stopped cancel(String key, String orderId, Cancel body) {
        body.validate(orderId);
        return idempotency.execute("SHEN", "LI-EXAM-05", key, new Cancellation(orderId, body),
                Stopped.class, () -> stop(orderId, body));
    }

    private Stopped stop(String orderId, Cancel body) {
        var order = lockOrder(orderId, body.examRequestIds());
        var queues = new ArrayList<ExamQueue>();
        for (var row : order.rows().values()) {
            if (!Set.of("PAID", "CHECKED_IN", "ASSIGNED", "CANCELLED").contains(row.getExamState())
                    || row.getFinishTime() != null || row.getExamResult() != null || row.getResultFileId() != null) {
                throw conflict("总单包含执行中、已完成或不可撤销的分项");
            }
            var queue = locks.queue(row.getExamRequestId());
            if (queue != null) {
                if (!Set.of("WAITING", "CALLING", "CANCELLED").contains(queue.getQueueState())
                        || queue.getFinishTime() != null) throw conflict("总单包含已执行的队列任务");
                if (!"CANCELLED".equals(queue.getQueueState())) queues.add(queue);
            }
        }
        // SH-EXAM-06 整单撤销。漏传已接收分项时不能确认整单已停止。
        if (!new HashSet<>(body.examRequestIds()).containsAll(order.rows().keySet())) {
            throw conflict("撤销清单未覆盖已接收的全部分项");
        }
        for (var row : order.rows().values()) {
            if (!cancelled(row) && locks.cancel(row.getId(), body.reason()) != 1) throw conflict("任务状态已变化");
        }
        for (var queue : queues) {
            if (locks.stopQueue(queue.getId()) != 1) throw conflict("队列状态已变化");
        }
        for (var guard : order.guards()) {
            if (!guard.stopped() && locks.markStopped(guard.id()) != 1) throw conflict("撤销标记写入失败");
        }
        return new Stopped(orderId, body.examRequestIds(), "STOPPED");
    }

    private record LockedOrder(List<Guard> guards, Map<String, ExamExecution> rows) {}

    // 所有入口先锁总单，再按固定顺序锁分项，最后锁执行行和队列。空单也可串行化。
    private LockedOrder lockOrder(String orderId, List<String> ids) {
        String owner = idempotency.hash(orderId);
        var guards = new ArrayList<Guard>();
        guards.add(guard("LI-EXAM-ORDER", orderId, owner));
        var sorted = new TreeSet<>(ids);
        for (String id : sorted) guards.add(guard("LI-EXAM-ITEM", id, owner));
        var rows = new LinkedHashMap<String, ExamExecution>();
        for (var row : locks.executions(Long.parseLong(orderId))) {
            rows.put(row.getExamRequestId().toString(), row);
        }
        for (String id : sorted) {
            if (!rows.containsKey(id) && locks.execution(Long.parseLong(id)) != null) {
                throw conflict("检查分项不属于该总单");
            }
        }
        return new LockedOrder(guards, rows);
    }

    private Guard guard(String scope, String key, String owner) {
        locks.ensure(IdWorker.getId(), scope, key, owner);
        var guard = locks.lock(scope, key);
        if (guard == null || !owner.equals(guard.owner())) throw conflict("检查分项归属冲突");
        return guard;
    }

    private static boolean cancelled(ExamExecution row) {
        return Boolean.TRUE.equals(row.getCancelled()) || "CANCELLED".equals(row.getExamState());
    }

    private static boolean sameOrder(ExamExecution row, Receive body) {
        return body.examOrderNo().equals(row.getExamOrderNo())
                && Long.valueOf(body.registrationId()).equals(row.getRegistrationId())
                && Long.valueOf(body.patientId()).equals(row.getPatientId())
                && Long.valueOf(body.doctorId()).equals(row.getOrderingDoctorId())
                && body.payOrderNo().equals(row.getPayOrderNo()) && "PAID".equals(row.getPayStatus());
    }

    private static boolean sameItem(ExamExecution row, Item item) {
        return Long.valueOf(item.medicalTechnologyId()).equals(row.getMedicalTechnologyId())
                && item.examType().equals(row.getExamType()) && item.requestInfo().equals(row.getRequestInfo())
                && item.itemName().equals(row.getItemName()) && item.itemPrice().compareTo(row.getItemPrice()) == 0
                && item.quantity().compareTo(row.getQuantity()) == 0;
    }

    private static ExamExecution snapshot(Receive body, Item item) {
        var row = new ExamExecution();
        row.setExamOrderId(Long.valueOf(body.examOrderId()));
        row.setExamOrderNo(body.examOrderNo());
        row.setRegistrationId(Long.valueOf(body.registrationId()));
        row.setPatientId(Long.valueOf(body.patientId()));
        row.setOrderingDoctorId(Long.valueOf(body.doctorId()));
        row.setPayOrderNo(body.payOrderNo());
        row.setPayStatus(body.payStatus());
        row.setExamState("PAID");
        row.setCancelled(false);
        row.setExamRequestId(Long.valueOf(item.examRequestId()));
        row.setMedicalTechnologyId(Long.valueOf(item.medicalTechnologyId()));
        row.setExamType(item.examType());
        row.setRequestInfo(item.requestInfo());
        row.setItemName(item.itemName());
        row.setItemPrice(item.itemPrice());
        row.setQuantity(item.quantity());
        return row;
    }

    private static BizException conflict(String message) {
        return new BizException(ErrorCode.CONFLICT, message);
    }
}
