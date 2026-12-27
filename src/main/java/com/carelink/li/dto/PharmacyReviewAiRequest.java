package com.carelink.li.dto;

/**
 * 余组 AI-002 POST /internal/v1/ai/structured 的请求体。
 */
public record PharmacyReviewAiRequest(String requestId,
                                      String sceneCode,
                                      String schemaVersion,
                                      PharmacyReviewAiInput input) {
}
