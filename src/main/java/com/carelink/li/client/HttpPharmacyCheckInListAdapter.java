package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ref.PharmacyCheckInPage;
import com.carelink.li.port.PharmacyCheckInListPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 沈组药房签到列表适配器（补充接口）。
 */
public class HttpPharmacyCheckInListAdapter implements PharmacyCheckInListPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpPharmacyCheckInListAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Shen shen = properties.getShen();
        this.restClient = HttpJsonSupport.restClient(shen.getBaseUrl(), shen.getConnectTimeoutMs(),
                shen.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = shen.getServiceToken();
    }

    @Override
    public PharmacyCheckInPage listCheckedIn(int page, int size) {
        try {
            String body = restClient.get()
                    .uri("/internal/shen/v1/pharmacy-check-ins"
                                    + "?checkInStatus=CHECKED_IN&pharmacyStatus=CHECKED_IN&page={page}&size={size}",
                            page, size)
                    .header("X-Service-Token", serviceToken)
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, PharmacyCheckInPage.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表接口尚未提供");
            }
            throw HttpJsonSupport.mapHttpFailure(e, "沈组待入队处方列表");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组待入队处方列表查询失败");
        }
    }
}
