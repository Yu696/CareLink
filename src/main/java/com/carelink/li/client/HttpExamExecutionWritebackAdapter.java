package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ExamExecutionWriteback;
import com.carelink.li.port.ExamExecutionWritebackPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 沈组 SH-EXAM-05 HTTP 适配器。
 */
public class HttpExamExecutionWritebackAdapter implements ExamExecutionWritebackPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpExamExecutionWritebackAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Shen shen = properties.getShen();
        this.restClient = HttpJsonSupport.restClient(shen.getBaseUrl(), shen.getConnectTimeoutMs(),
                shen.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = shen.getServiceToken();
    }

    @Override
    public void writeExecution(String examRequestId, ExamExecutionWriteback payload, String idempotencyKey) {
        try {
            String body = restClient.post()
                    .uri("/internal/shen/v1/exam-requests/{examRequestId}/execution", examRequestId)
                    .contentType(HttpJsonSupport.json())
                    .header("X-Service-Token", serviceToken)
                    .header("Idempotency-Key", idempotencyKey)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
            JsonNode root = HttpJsonSupport.readTree(objectMapper, body);
            if (root == null || !root.has("code") || root.get("code").asInt() != 200) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组检查执行回写返回失败");
            }
        } catch (RestClientResponseException e) {
            throw HttpJsonSupport.mapHttpFailure(e, "沈组检查执行回写");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组检查执行回写失败");
        }
    }
}
