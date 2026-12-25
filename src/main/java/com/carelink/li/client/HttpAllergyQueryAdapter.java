package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.port.AllergyQueryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 沈组 SH-EMR-01 HTTP 适配器。失败不得返回空结果冒充无过敏。
 */
public class HttpAllergyQueryAdapter implements AllergyQueryPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpAllergyQueryAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Shen shen = properties.getShen();
        this.restClient = HttpJsonSupport.restClient(shen.getBaseUrl(), shen.getConnectTimeoutMs(),
                shen.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = shen.getServiceToken();
    }

    @Override
    public AllergyView getAllergies(String patientId, String registrationId, String purpose) {
        try {
            String body = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/internal/shen/v1/patients/{patientId}/allergies")
                            .queryParam("purpose", purpose)
                            .queryParam("registrationId", registrationId)
                            .build(patientId))
                    .header("X-Service-Token", serviceToken)
                    .retrieve()
                    .body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, AllergyView.class);
        } catch (RestClientResponseException e) {
            throw HttpJsonSupport.mapHttpFailure(e, "沈组过敏史");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组过敏史查询失败");
        }
    }
}
