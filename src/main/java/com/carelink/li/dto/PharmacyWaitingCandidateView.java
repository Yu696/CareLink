package com.carelink.li.dto;

import java.time.Instant;

/**
 * 待入队处方候选项。处方来自沈组药房签到列表；enqueued/queueState 来自李组本地队列。
 */
public record PharmacyWaitingCandidateView(String prescriptionNo,
                                           String registrationId,
                                           String patientId,
                                           String patientName,
                                           Instant checkedInAt,
                                           String pharmacyStatus,
                                           boolean enqueued,
                                           String queueState) {
}
