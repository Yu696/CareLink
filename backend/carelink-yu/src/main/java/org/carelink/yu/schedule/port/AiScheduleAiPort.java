package org.carelink.yu.schedule.port;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.ai.AiService;
import org.springframework.stereotype.Component;

/** 排班模块调用公共 AI 的真实适配器，对接 AI-002 结构化输出（sceneCode=SCHEDULE_RULE_PARSE）。 */
@Component
@RequiredArgsConstructor
public class AiScheduleAiPort implements ScheduleAiPort {

    private final AiService aiService;
    private final ObjectMapper objectMapper;

    @Override
    public AiStructuredResponse structured(AiStructuredRequest request) {
        JsonNode input = objectMapper.valueToTree(request.input());
        AiService.Output out = aiService.structured(
                new AiService.Structured(request.requestId(), request.sceneCode(), request.schemaVersion(), input));
        return new AiStructuredResponse(out.requestId(), out.modelVersion(), out.promptVersion(), out.output());
    }
}
