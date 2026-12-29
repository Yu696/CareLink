package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.PaymentCloseRequest;
import com.carelink.li.dto.PaymentCloseResult;
import com.carelink.li.dto.PaymentCreateRequest;
import com.carelink.li.dto.PaymentCreateResult;
import com.carelink.li.dto.PaymentOrderView;
import com.carelink.li.dto.PaymentRefundRequest;
import com.carelink.li.dto.PaymentRefundResult;
import com.carelink.li.port.PaymentPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 余组公共缴费 PAY-C01～PAY-C04 HTTP 适配器（/internal/v1/pay/...）。
 * 使用李组服务凭据 X-Service-Token；不建本地支付主表。
 */
public class HttpPaymentAdapter implements PaymentPort {

    private static final String DEPENDENCY = "余组公共缴费";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpPaymentAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Yu yu = properties.getYu();
        this.restClient = HttpJsonSupport.restClient(yu.getBaseUrl(), yu.getConnectTimeoutMs(),
                yu.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = yu.getServiceToken();
    }

    @Override
    public PaymentCreateResult createOrder(PaymentCreateRequest request, String idempotencyKey) {
        return post("/internal/v1/pay/orders", request, idempotencyKey, PaymentCreateResult.class,
                "余组 PAY-C01 建单");
    }

    @Override
    public PaymentOrderView getOrder(String payOrderNo) {
        try {
            var call = restClient.get()
                    .uri("/internal/v1/pay/orders/{payOrderNo}", payOrderNo)
                    .header("X-Service-Token", serviceToken);
            String body = call.retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, PaymentOrderView.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) return null;
            throw HttpJsonSupport.mapHttpFailure(e, "余组 PAY-C02 查单");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C02 查单失败");
        }
    }

    @Override
    public PaymentRefundResult refund(PaymentRefundRequest request, String idempotencyKey) {
        return post("/internal/v1/pay/refunds", request, idempotencyKey, PaymentRefundResult.class,
                "余组 PAY-C03 退款");
    }

    @Override
    public PaymentCloseResult closeOrder(PaymentCloseRequest request, String idempotencyKey) {
        try {
            var call = restClient.post()
                    .uri("/internal/v1/pay/orders/{payOrderNo}/close",
                            request == null ? null : request.payOrderNo())
                    .header("X-Service-Token", serviceToken)
                    .contentType(MediaType.APPLICATION_JSON);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                call.header("Idempotency-Key", idempotencyKey);
            }
            String body = call.body(new CloseBody(request.bizType(), request.bizOrderNo(), request.reasonCode()))
                    .retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, PaymentCloseResult.class);
        } catch (RestClientResponseException e) {
            throw HttpJsonSupport.mapHttpFailure(e, "余组 PAY-C04 关单");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组 PAY-C04 关单失败");
        }
    }

    private <T> T post(String path, Object request, String idempotencyKey, Class<T> responseType,
                       String dependency) {
        try {
            var call = restClient.post().uri(path)
                    .header("X-Service-Token", serviceToken)
                    .contentType(MediaType.APPLICATION_JSON);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                call.header("Idempotency-Key", idempotencyKey);
            }
            String body = call.body(request).retrieve().body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return objectMapper.treeToValue(data, responseType);
        } catch (RestClientResponseException e) {
            throw HttpJsonSupport.mapHttpFailure(e, dependency);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, dependency + "失败");
        }
    }

    private record CloseBody(String bizType, String bizOrderNo, String reasonCode) {
    }
}
