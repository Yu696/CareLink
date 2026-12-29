package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ref.EmrSummaryView;
import com.carelink.li.port.EmrSummaryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 沈组 SH-EMR-02 HTTP 适配器。
 */
public class HttpEmrSummaryAdapter implements EmrSummaryPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpEmrSummaryAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Shen shen = properties.getShen();
        this.restClient = HttpJsonSupport.restClient(shen.getBaseUrl(), shen.getConnectTimeoutMs(),
                shen.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = shen.getServiceToken();
    }

    @Override
    public EmrSummaryView getSummary(String registrationId) {
        try {
            String body = restClient.get()
                    .uri("/internal/shen/v1/outpatient-visits/{registrationId}/emr-summary?purpose=EXAM_DIAGNOSIS", registrationId)
                    .header("X-Service-Token", serviceToken)
                    .retrieve()
                    .body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, EmrSummaryView.class);
        } catch (RestClientResponseException e) {
            throw HttpJsonSupport.mapHttpFailure(e, "沈组门诊病历摘要");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组门诊病历摘要查询失败");
        }
    }
}
