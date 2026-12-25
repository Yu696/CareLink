package org.carelink.yu.payment;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.payment.PaymentService.PaymentView;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/** 患者 Web · 模拟收银台（OP-06、OP-07、OP-10），仅本账号订单。 */
@RestController
@RequiredArgsConstructor
public class PaymentController {
    private final PaymentService payments;

    @PostMapping("/api/v1/pay/orders/{payOrderNo}/pay")
    @SecurityRequirement(name = "bearer")
    public Result<PaymentView> pay(@PathVariable String payOrderNo) {
        return Result.ok(payments.payWeb(payOrderNo, SecurityUtils.currentUser()), MDC.get("traceId"));
    }

    @GetMapping("/api/v1/pay/orders/by-biz")
    @SecurityRequirement(name = "bearer")
    public Result<PaymentView> byBiz(@RequestParam String bizType, @RequestParam String bizOrderNo) {
        return Result.ok(payments.findOwnByBiz(bizType, bizOrderNo, SecurityUtils.currentUser()),
                MDC.get("traceId"));
    }

    @GetMapping("/api/v1/pay/orders/{payOrderNo}")
    @SecurityRequirement(name = "bearer")
    public Result<PaymentView> detail(@PathVariable String payOrderNo) {
        return Result.ok(payments.findOwnByPayOrderNo(payOrderNo, SecurityUtils.currentUser()),
                MDC.get("traceId"));
    }
}
