package com.carelink.li.dto;

import java.util.List;

/**
 * LI-WS-08 返回：AI 审方建议（PASS/REJECT/UNCHECKED）+ 说明 + warnings，绝不等同于药师最终决定。
 * allergyFetched=false 表示未成功取得沈组过敏史（此时 allergyStatus 为 null，不能当作无过敏）。
 */
public record AiReviewResponse(String reviewId,
                               String prescriptionNo,
                               String registrationId,
                               String patientId,
                               String aiSuggestion,
                               String aiRemark,
                               List<String> warnings,
                               String allergyStatus,
                               boolean allergyFetched,
                               boolean interactionUnchecked) {

    public AiReviewResponse {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
