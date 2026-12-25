package com.carelink.li.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PharmacyQueueCallRequest;
import com.carelink.li.dto.PharmacyQueueEnqueueRequest;
import com.carelink.li.dto.PharmacyQueueEntryView;
import com.carelink.li.dto.PharmacyQueueListResponse;
import com.carelink.li.dto.ref.PharmacyCheckInView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.port.PharmacyCheckInPort;
import com.carelink.li.port.PrescriptionQueryPort;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;

/**
 * 药房队列：LI-WS-05 入队、LI-WS-06 候药队列、LI-WS-07 叫号。
 *
 * <ul>
 *   <li>入队前必须查询沈组 SH-CHK-04，只有 checkInStatus=CHECKED_IN 才可入队；</li>
 *   <li>排队序号按全局递增生成，排队时间取沈组 checkedInAt，重试不重排（prescription_no 唯一）；</li>
 *   <li>叫号只取 check_in_time 最早（同时间按 id 升序）的 WAITING 处方，改为 CALLING 并记录 call_time/pharmacist_id；</li>
 *   <li>两个写接口都要求 Idempotency-Key，重复请求返回首次结果，不重复入队、不重复叫号。</li>
 * </ul>
 */
@Service
public class PharmacyQueueService {

    public static final String ACTION_ENQUEUE = "LI-WS-05";
    public static final String ACTION_CALL = "LI-WS-07";
    public static final String CALLER_ENQUEUE = "li-pharmacy-workstation";

    public static final String STATE_WAITING = "WAITING";
    public static final String STATE_CALLING = "CALLING";
    public static final String STATE_SERVING = "SERVING";
    public static final String STATE_DONE = "DONE";
    public static final String CHECK_IN_STATUS_CHECKED_IN = "CHECKED_IN";

    private static final Set<String> VALID_STATES = Set.of(STATE_WAITING, STATE_CALLING, STATE_SERVING, STATE_DONE);
    /** 这些状态说明处方在本轮药房流程中已结束，不允许重新入队。 */
    private static final Set<String> NON_ENQUEUEABLE_STATUSES = Set.of("DISPENSED", "REJECTED", "RETURNED", "CANCELLED");
    private static final int MAX_PRESCRIPTION_NO_LENGTH = 32;

    /** 入队幂等指纹。 */
    public record EnqueueFingerprint(String prescriptionNo) {
    }

    /** 叫号幂等指纹。 */
    public record CallFingerprint(String doctorId) {
    }

    private final PharmacyQueueMapper queueMapper;
    private final IdempotencyService idempotencyService;
    private final PharmacyCheckInPort pharmacyCheckInPort;
    private final PrescriptionQueryPort prescriptionQueryPort;
    private final PharmacistQualificationService qualificationService;

    public PharmacyQueueService(PharmacyQueueMapper queueMapper,
                                IdempotencyService idempotencyService,
                                PharmacyCheckInPort pharmacyCheckInPort,
                                PrescriptionQueryPort prescriptionQueryPort,
                                PharmacistQualificationService qualificationService) {
        this.queueMapper = queueMapper;
        this.idempotencyService = idempotencyService;
        this.pharmacyCheckInPort = pharmacyCheckInPort;
        this.prescriptionQueryPort = prescriptionQueryPort;
        this.qualificationService = qualificationService;
    }

    // ------------------------------------------------------------------ LI-WS-05

    @Transactional
    public PharmacyQueueEntryView enqueue(String idempotencyKey, PharmacyQueueEnqueueRequest request) {
        String prescriptionNo = requirePrescriptionNo(request == null ? null : request.prescriptionNo());
        return idempotencyService.execute(CALLER_ENQUEUE, ACTION_ENQUEUE, idempotencyKey,
                new EnqueueFingerprint(prescriptionNo), PharmacyQueueEntryView.class,
                () -> doEnqueue(prescriptionNo));
    }

    private PharmacyQueueEntryView doEnqueue(String prescriptionNo) {
        // 重试不得重排：已入队直接返回原记录，不再调用沈组，也不改变 checkInTime / queueNumber / queueState。
        PharmacyQueue existing = findByPrescriptionNo(prescriptionNo);
        if (existing != null) {
            return toView(existing);
        }

        PharmacyCheckInView checkIn = pharmacyCheckInPort.getCheckIn(prescriptionNo);
        if (checkIn == null || !CHECK_IN_STATUS_CHECKED_IN.equals(checkIn.getCheckInStatus())) {
            throw new BizException(ErrorCode.UNPROCESSABLE, "患者未完成药房签到，不能入队");
        }
        if (checkIn.getPrescriptionNo() != null && !prescriptionNo.equals(checkIn.getPrescriptionNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组签到响应的处方号与请求不一致");
        }
        Instant checkedInAt = parseUpstreamInstant(checkIn.getCheckedInAt());

        PrescriptionView prescription = prescriptionQueryPort.getPrescription(prescriptionNo);
        if (prescription == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "处方不存在: " + prescriptionNo);
        }
        if (prescription.getPrescriptionNo() != null && !prescriptionNo.equals(prescription.getPrescriptionNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方响应的处方号与请求不一致");
        }
        if (prescription.getPharmacyStatus() != null
                && NON_ENQUEUEABLE_STATUSES.contains(prescription.getPharmacyStatus())) {
            throw new BizException(ErrorCode.CONFLICT, "处方当前状态不允许入队: " + prescription.getPharmacyStatus());
        }
        if (checkIn.getRegistrationId() != null && prescription.getRegistrationId() != null
                && !checkIn.getRegistrationId().equals(prescription.getRegistrationId())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组签到与处方的挂号信息不一致");
        }
        long patientId = parseUpstreamLong(prescription.getPatientId(), "patientId");
        long registrationId = parseUpstreamLong(prescription.getRegistrationId(), "registrationId");

        Integer currentMax = queueMapper.selectMaxQueueNumber();
        int queueNumber = (currentMax == null ? 0 : currentMax) + 1;
        Instant now = Instant.now();
        PharmacyQueue queue = new PharmacyQueue();
        queue.setPrescriptionNo(prescriptionNo);
        queue.setRegistrationId(registrationId);
        queue.setPatientId(patientId);
        queue.setQueueNumber(queueNumber);
        queue.setQueueState(STATE_WAITING);
        queue.setCheckInTime(checkedInAt);
        queue.setCreatedAt(now);
        queue.setUpdatedAt(now);
        try {
            queueMapper.insert(queue);
        } catch (DuplicateKeyException e) {
            // 并发重试：另一个请求已经写入同一处方，按业务键返回已存在的记录。
            PharmacyQueue raced = findByPrescriptionNo(prescriptionNo);
            if (raced != null) {
                return toView(raced);
            }
            throw new BizException(ErrorCode.CONFLICT, "该处方已在药房队列中");
        }
        return toView(queue);
    }

    // ------------------------------------------------------------------ LI-WS-06

    /**
     * 候药队列列表，按沈组签到时间先到先得（check_in_time ASC, id ASC）。
     *
     * @param queueState 可选过滤：WAITING / CALLING / SERVING / DONE；为空返回全部状态
     */
    public PharmacyQueueListResponse list(String queueState) {
        String state = queueState == null ? null : queueState.strip();
        if (state != null && state.isEmpty()) {
            state = null;
        }
        if (state != null && !VALID_STATES.contains(state)) {
            throw new BizException(ErrorCode.INVALID, "queueState 不合法，可选 WAITING/CALLING/SERVING/DONE");
        }
        LambdaQueryWrapper<PharmacyQueue> query = Wrappers.<PharmacyQueue>lambdaQuery()
                .orderByAsc(PharmacyQueue::getCheckInTime)
                .orderByAsc(PharmacyQueue::getId);
        if (state != null) {
            query.eq(PharmacyQueue::getQueueState, state);
        }
        List<PharmacyQueueEntryView> items = queueMapper.selectList(query).stream()
                .map(PharmacyQueueService::toView)
                .toList();
        return new PharmacyQueueListResponse(items);
    }

    // ------------------------------------------------------------------ LI-WS-07

    @Transactional
    public PharmacyQueueEntryView call(String idempotencyKey, PharmacyQueueCallRequest request) {
        long doctorId = PharmacistQualificationService.parseDoctorId(request == null ? null : request.doctorId());
        String doctorText = String.valueOf(doctorId);
        return idempotencyService.execute(doctorText, ACTION_CALL, idempotencyKey,
                new CallFingerprint(doctorText), PharmacyQueueEntryView.class,
                () -> doCall(doctorId));
    }

    private PharmacyQueueEntryView doCall(long doctorId) {
        // 先核验药师资格，未通过不占用队首处方。
        qualificationService.requireOnDutyPharmacist(String.valueOf(doctorId));
        PharmacyQueue next = queueMapper.selectOne(Wrappers.<PharmacyQueue>lambdaQuery()
                .eq(PharmacyQueue::getQueueState, STATE_WAITING)
                .orderByAsc(PharmacyQueue::getCheckInTime)
                .orderByAsc(PharmacyQueue::getId)
                .last("LIMIT 1 FOR UPDATE"));
        if (next == null) {
            throw new BizException(ErrorCode.CONFLICT, "当前没有等待叫号的候药处方");
        }
        Instant now = Instant.now();
        next.setQueueState(STATE_CALLING);
        next.setCallTime(now);
        next.setPharmacistId(doctorId);
        next.setUpdatedAt(now);
        queueMapper.updateById(next);
        return toView(next);
    }

    // ------------------------------------------------------------------ helpers

    private PharmacyQueue findByPrescriptionNo(String prescriptionNo) {
        return queueMapper.selectOne(Wrappers.<PharmacyQueue>lambdaQuery()
                .eq(PharmacyQueue::getPrescriptionNo, prescriptionNo));
    }

    private static String requirePrescriptionNo(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.INVALID, "prescriptionNo 不能为空");
        }
        String value = raw.strip();
        if (value.length() > MAX_PRESCRIPTION_NO_LENGTH) {
            throw new BizException(ErrorCode.INVALID, "prescriptionNo 长度不能超过 " + MAX_PRESCRIPTION_NO_LENGTH);
        }
        return value;
    }

    private static Instant parseUpstreamInstant(String text) {
        if (text == null || text.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组返回的签到时间 checkedInAt 缺失");
        }
        try {
            return OffsetDateTime.parse(text.strip()).toInstant();
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组返回的签到时间 checkedInAt 格式不合法");
        }
    }

    private static long parseUpstreamLong(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方数据缺少有效的 " + field);
        }
        try {
            long value = Long.parseLong(raw.strip());
            if (value <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方数据缺少有效的 " + field);
        }
    }

    private static PharmacyQueueEntryView toView(PharmacyQueue queue) {
        return new PharmacyQueueEntryView(
                queue.getId() == null ? null : String.valueOf(queue.getId()),
                queue.getPrescriptionNo(),
                queue.getRegistrationId() == null ? null : String.valueOf(queue.getRegistrationId()),
                queue.getPatientId() == null ? null : String.valueOf(queue.getPatientId()),
                queue.getQueueNumber(),
                queue.getQueueState(),
                queue.getCheckInTime(),
                queue.getCallTime(),
                queue.getPharmacistId() == null ? null : String.valueOf(queue.getPharmacistId()),
                queue.getFinishTime(),
                queue.getCreatedAt(),
                queue.getUpdatedAt());
    }
}
