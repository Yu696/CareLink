package com.carelink.li.dto;

import java.time.Instant;

/**
 * 药房队列条目返回结构（LI-WS-05 / LI-WS-06 / LI-WS-07 共用）。ID 一律字符串，时间为带偏移 ISO 8601。
 */
public record PharmacyQueueEntryView(String id,
                                     String prescriptionNo,
                                     String registrationId,
                                     String patientId,
                                     Integer queueNumber,
                                     String queueState,
                                     Instant checkInTime,
                                     Instant callTime,
                                     String pharmacistId,
                                     Instant finishTime,
                                     Instant createdAt,
                                     Instant updatedAt) {
}
