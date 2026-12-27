package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ai.AiStructuredRequest;
import com.carelink.li.port.AiStructuredPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 余组 AI-002 HTTP 适配器。从统一响应的 data.output 读取业务字段。
 */
public class HttpAiStructuredAdapter implements AiStructuredPort {

    private static final String PATH = "/internal/v1/ai/structured";
    private static final String SCHEMA_VERSION = "1";
    private static final int MAX_INPUT_CHARS = 48000;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpAiStructuredAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Ai ai = properties.getAi();
        this.restClient = HttpJsonSupport.restClient(ai.getBaseUrl(), ai.getConnectTimeoutMs(), ai.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = ai.getServiceToken();
    }

    @Override
    public JsonNode invoke(String requestId, String sceneCode, Object input) {
        String compactInput;
        try {
            compactInput = objectMapper.writeValueAsString(input);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INVALID, "AI 输入无法序列化");
        }
        if (compactInput.length() > MAX_INPUT_CHARS) {
            throw new BizException(ErrorCode.INVALID, "AI 输入超过长度限制");
        }
        AiStructuredRequest request = new AiStructuredRequest(requestId, sceneCode, SCHEMA_VERSION, input);
        try {
            String body = restClient.post()
                    .uri(PATH)
                    .contentType(HttpJsonSupport.json())
                    .header("X-Service-Token", serviceToken)
                    .body(request)
                    .retrieve()
                    .body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(HttpJsonSupport.readTree(objectMapper, body));
            JsonNode output = data.get("output");
            if (output == null || output.isNull() || !output.isObject()) {
                throw new BizException(ErrorCode.UNPROCESSABLE, "公共 AI 成功响应缺少 output");
            }
            return output;
        } catch (RestClientResponseException e) {
            throw HttpJsonSupport.mapHttpFailure(e, "余组公共 AI");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组公共 AI 调用失败");
        }
    }
}
