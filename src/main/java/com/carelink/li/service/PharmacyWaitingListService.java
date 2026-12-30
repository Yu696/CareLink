package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PharmacyWaitingCandidatePage;
import com.carelink.li.dto.PharmacyWaitingCandidateView;
import com.carelink.li.dto.ref.PharmacyCheckInPage;
import com.carelink.li.dto.ref.PharmacyCheckInView;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.port.PharmacyCheckInListPort;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 药房待入队处方列表：读取沈组已签到、未审方的处方，并标记李组本地是否已经入队。
 * <p>该列表只提供服务端已有数据，不从浏览器接收处方号；实际入队仍调用原有 LI-WS-05，
 * 由李组再次查询沈组签到和处方状态后落本地队列。</p>
 */
@Service
public class PharmacyWaitingListService {

    public static final int MAX_PAGE_SIZE = 100;

    private final PharmacyCheckInListPort checkInListPort;
    private final PharmacyQueueMapper queueMapper;

    public PharmacyWaitingListService(PharmacyCheckInListPort checkInListPort,
                                      PharmacyQueueMapper queueMapper) {
        this.checkInListPort = checkInListPort;
        this.queueMapper = queueMapper;
    }

    public PharmacyWaitingCandidatePage list(int page, int size) {
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.INVALID,
                    "page 必须为正数，size 范围为 1～" + MAX_PAGE_SIZE);
        }
        PharmacyCheckInPage source = checkInListPort.listCheckedIn(page, size);
        if (source == null) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表返回为空");
        }
        List<PharmacyCheckInView> rows = source.items() == null ? List.of() : source.items();
        if (source.total() < 0) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表总数不合法");
        }

        List<ValidatedRow> validated = new ArrayList<ValidatedRow>();
        List<String> prescriptionNos = new ArrayList<String>();
        for (PharmacyCheckInView row : rows) {
            if (row == null) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表包含空项");
            }
            if (!"CHECKED_IN".equals(row.getCheckInStatus())) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表返回了未签到处方");
            }
            String prescriptionNo = requiredText(row.getPrescriptionNo(), "prescriptionNo");
            if (prescriptionNo.length() > PharmacyRules.MAX_PRESCRIPTION_NO_LENGTH) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方号长度不合法");
            }
            String registrationId = Long.toString(positiveId(row.getRegistrationId(), "registrationId"));
            String patientId = Long.toString(positiveId(row.getPatientId(), "patientId"));
            Instant checkedInAt = PharmacyRules.parseUpstreamInstant(row.getCheckedInAt());
            validated.add(new ValidatedRow(prescriptionNo, registrationId, patientId,
                    trimToNull(row.getPatientName()), checkedInAt, trimToNull(row.getPharmacyStatus())));
            prescriptionNos.add(prescriptionNo);
        }

        Map<String, PharmacyQueue> localByPrescription = new HashMap<String, PharmacyQueue>();
        if (!prescriptionNos.isEmpty()) {
            List<PharmacyQueue> local = queueMapper.selectList(Wrappers.<PharmacyQueue>query()
                    .in("prescription_no", prescriptionNos));
            if (local != null) {
                for (PharmacyQueue queue : local) {
                    if (queue != null && queue.getPrescriptionNo() != null) {
                        localByPrescription.put(queue.getPrescriptionNo(), queue);
                    }
                }
            }
        }

        List<PharmacyWaitingCandidateView> items = validated.stream().map(row -> {
            PharmacyQueue queue = localByPrescription.get(row.prescriptionNo());
            return new PharmacyWaitingCandidateView(row.prescriptionNo(), row.registrationId(), row.patientId(),
                    row.patientName(), row.checkedInAt(), row.pharmacyStatus(),
                    queue != null, queue == null ? null : queue.getQueueState());
        }).toList();
        return new PharmacyWaitingCandidatePage(items, page, size, source.total());
    }

    private static String requiredText(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表缺少有效的 " + field);
        }
        return raw.strip();
    }

    private static long positiveId(String raw, String field) {
        try {
            long value = Long.parseLong(requiredText(raw, field));
            if (value <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表缺少有效的 " + field);
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        return value.isEmpty() ? null : value;
    }

    private record ValidatedRow(String prescriptionNo, String registrationId, String patientId,
                                String patientName, Instant checkedInAt, String pharmacyStatus) {
    }
}
