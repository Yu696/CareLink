package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.port.PrescriptionWritebackPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 沈组 SH-RX-07 HTTP 适配器：
 * POST /internal/shen/v1/prescriptions/{prescriptionNo}/pharmacy-status。
 */
public class HttpPrescriptionWritebackAdapter implements PrescriptionWritebackPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpPrescriptionWritebackAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Shen shen = properties.getShen();
        this.restClient = HttpJsonSupport.restClient(shen.getBaseUrl(), shen.getConnectTimeoutMs(),
                shen.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = shen.getServiceToken();
    }

    @Override
    public void writePharmacyStatus(String prescriptionNo, PharmacyStatusWriteback request,
                                    String idempotencyKey) {
        try {
            var call = restClient.post()
                    .uri("/internal/shen/v1/prescriptions/{prescriptionNo}/pharmacy-status", prescriptionNo)
                    .header("X-Service-Token", serviceToken)
                    .contentType(MediaType.APPLICATION_JSON);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                call.header("Idempotency-Key", idempotencyKey);
            }
            String body = call.body(request).retrieve().body(String.class);
            JsonNode root = HttpJsonSupport.readTree(objectMapper, body);
            if (root == null || root.path("code").asInt() != 200) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组药房状态回写失败");
            }
        } catch (RestClientResponseException e) {
            throw HttpJsonSupport.mapHttpFailure(e, "沈组药房状态回写");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组药房状态回写失败");
        }
    }
}
