package com.carelink.li.port;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 余组公共 AI-002：POST /internal/v1/ai/structured。
 * 成功时返回 data.output；失败抛出 BizException，由调用方按场景降级。
 */
public interface AiStructuredPort {

    JsonNode invoke(String requestId, String sceneCode, Object input);
}
