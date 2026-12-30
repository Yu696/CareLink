package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ref.RegistrationSummaryView;
import com.carelink.li.port.RegistrationSummaryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 余组 R035 挂号摘要适配器；补充读取 userId 以支持药费付款账号自动带入。
 */
public class HttpRegistrationSummaryAdapter implements RegistrationSummaryPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpRegistrationSummaryAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Yu yu = properties.getYu();
        this.restClient = HttpJsonSupport.restClient(yu.getBaseUrl(), yu.getConnectTimeoutMs(),
                yu.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = yu.getServiceToken();
    }

    @Override
    public RegistrationSummaryView getSummary(String registrationId, String patientId) {
        try {
            String body = restClient.get()
                    .uri("/internal/v1/registration/orders/{registrationId}/summary?patientId={patientId}",
                            registrationId, patientId)
                    .header("X-Service-Token", serviceToken)
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, RegistrationSummaryView.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) return null;
            throw HttpJsonSupport.mapHttpFailure(e, "余组挂号摘要");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组挂号摘要查询失败");
        }
    }
}
