package com.carelink.li.dto;

import java.time.Instant;

/**
 * LI-WS-09 返回：被写入药师决定的审方记录。
 */
public record ReviewDecisionResponse(String reviewId,
                                     String prescriptionNo,
                                     String registrationId,
                                     String patientId,
                                     String pharmacistId,
                                     String aiSuggestion,
                                     String aiRemark,
                                     String finalDecision,
                                     String finalRemark,
                                     Instant reviewedAt) {
}
