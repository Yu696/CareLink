package org.carelink.yu.payment;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.Result;
import org.carelink.yu.payment.PaymentService.CloseVO;
import org.carelink.yu.payment.PaymentService.PaymentCreate;
import org.carelink.yu.payment.PaymentService.PaymentOrderCreateVO;
import org.carelink.yu.payment.PaymentService.PaymentOrderInternalVO;
import org.carelink.yu.payment.PaymentService.RefundCreateVO;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;
import org.carelink.yu.auth.ServiceIdentity;

/** 受信服务 · 跨组缴费接口 PAY-C01~04（住院、检查、药费），仅 X-Service-Token 可访问。 */
@RestController
@RequiredArgsConstructor
public class InternalPaymentController {
    private final PaymentService payments;
    private final PaymentIdempotencyService idempotency;

    public record RefundRequest(String payOrderNo, String bizType, String bizOrderNo, String reasonCode,
                                String reason) {}

    public record CloseRequest(String bizType, String bizOrderNo, String reasonCode) {}

    private record CloseFingerprint(String payOrderNo, String bizType, String bizOrderNo, String reasonCode) {}

    @SecurityRequirement(name = "internal")
    @PostMapping("/internal/v1/pay/orders")
    public Result<PaymentOrderCreateVO> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PaymentCreate input) {
        if (input == null || "REGISTRATION".equals(input.bizType())) throw new BusinessException(ErrorCode.INVALID);
        ServiceIdentity.current().requirePayment(input.bizType());
        var result = idempotency.execute("PAY-C01", idempotencyKey, input, PaymentOrderCreateVO.class,
                () -> payments.createOrderInternal(input));
        return Result.ok(result, MDC.get("traceId"));
    }

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/pay/orders/{payOrderNo}")
    public Result<PaymentOrderInternalVO> detail(@PathVariable String payOrderNo) {
        return Result.ok(authorizedOrder(payOrderNo), MDC.get("traceId"));
    }

    private PaymentOrderInternalVO authorizedOrder(String payOrderNo) {
        var order = payments.findInternal(payOrderNo);
        ServiceIdentity.current().requirePayment(order.bizType());
        return order;
    }

    @SecurityRequirement(name = "internal")
    @PostMapping("/internal/v1/pay/refunds")
    public Result<RefundCreateVO> refund(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody RefundRequest input) {
        if (input == null) throw new BusinessException(ErrorCode.INVALID);
        authorizedOrder(input.payOrderNo());
        var result = idempotency.execute("PAY-C03", idempotencyKey, input, RefundCreateVO.class,
                () -> payments.refundFullInternal(input.payOrderNo(), input.bizType(), input.bizOrderNo(),
                        input.reasonCode(), input.reason()));
        return Result.ok(result, MDC.get("traceId"));
    }

    @SecurityRequirement(name = "internal")
    @PostMapping("/internal/v1/pay/orders/{payOrderNo}/close")
    public Result<CloseVO> close(@PathVariable String payOrderNo,
                                 @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                 @RequestBody CloseRequest input) {
        if (input == null) throw new BusinessException(ErrorCode.INVALID);
        authorizedOrder(payOrderNo);
        var fingerprint = new CloseFingerprint(payOrderNo, input.bizType(), input.bizOrderNo(), input.reasonCode());
        var result = idempotency.execute("PAY-C04", idempotencyKey, fingerprint, CloseVO.class,
                () -> payments.closeUnpaidInternal(payOrderNo, input.bizType(), input.bizOrderNo(),
                        input.reasonCode()));
        return Result.ok(result, MDC.get("traceId"));
    }
}
