package com.carelink.li.dto.ai;

/**
 * 余组 AI-002 请求体。
 */
public record AiStructuredRequest(String requestId, String sceneCode, String schemaVersion, Object input) {
}
