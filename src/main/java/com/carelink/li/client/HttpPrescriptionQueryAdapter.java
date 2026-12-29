package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.port.PrescriptionQueryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 沈组 SH-RX-06 HTTP 适配器：GET /internal/shen/v1/prescriptions/{prescriptionNo}。
 */
public class HttpPrescriptionQueryAdapter implements PrescriptionQueryPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpPrescriptionQueryAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Shen shen = properties.getShen();
        this.restClient = HttpJsonSupport.restClient(shen.getBaseUrl(), shen.getConnectTimeoutMs(),
                shen.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = shen.getServiceToken();
    }

    @Override
    public PrescriptionView getPrescription(String prescriptionNo) {
        try {
            String body = restClient.get()
                    .uri("/internal/shen/v1/prescriptions/{prescriptionNo}", prescriptionNo)
                    .header("X-Service-Token", serviceToken)
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, PrescriptionView.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) return null;
            throw HttpJsonSupport.mapHttpFailure(e, "沈组处方查询");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方查询失败");
        }
    }
}
