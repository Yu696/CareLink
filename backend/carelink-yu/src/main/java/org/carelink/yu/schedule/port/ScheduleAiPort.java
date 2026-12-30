package org.carelink.yu.schedule.port;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 排班模块调用公共 AI（余）的组内端口：对应 AI-002 结构化输出（sceneCode = SCHEDULE_RULE_PARSE）。
 * 余交付真实公共 AI 服务后注册为 Spring Bean 即可自动替换本地默认桩。
 */
public interface ScheduleAiPort {

    record AiStructuredRequest(
            String requestId,
            String sceneCode,
            String schemaVersion,
            Map<String, Object> input
    ) {
    }

    record AiStructuredResponse(
            String requestId,
            String modelVersion,
            String promptVersion,
            JsonNode output
    ) {
    }

    AiStructuredResponse structured(AiStructuredRequest request);
}
