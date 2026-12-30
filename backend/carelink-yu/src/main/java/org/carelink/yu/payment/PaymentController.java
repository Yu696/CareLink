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
    private final PatientCheckInService checkIns;

    @GetMapping("/api/v1/pay/orders")
    @SecurityRequirement(name = "bearer")
    public Result<org.carelink.common.PageResult<PaymentService.Summary>> list(
            @RequestParam(required = false) String bizType, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
        SecurityUtils.requireRole("PATIENT");
        return Result.ok(payments.listOwn(SecurityUtils.currentUser(), bizType, status, page, size), MDC.get("traceId"));
    }

    @PostMapping("/api/v1/pay/orders/{payOrderNo}/check-in")
    @SecurityRequirement(name = "bearer")
    public Result<PatientCheckInService.Receipt> checkIn(@PathVariable String payOrderNo,
            @RequestParam(required = false) Long sourceId, @RequestHeader("Authorization") String bearer) {
        var order = payments.requireCheckIn(payOrderNo, SecurityUtils.currentUser(), sourceId);
        return Result.ok(checkIns.submit(order, sourceId, bearer), MDC.get("traceId"));
    }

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
