package org.carelink.yu.registration.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.registration.dto.OrderView;
import org.carelink.yu.registration.dto.RegistrationSummaryView;
import org.carelink.yu.registration.dto.VisitValidView;
import org.carelink.yu.registration.service.RegistrationOrderService;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

/** R020、R021、R024、R026、R035：供受信服务调用，实际操作人经 X-Actor-User-Id 传入。 */
@RestController
@RequestMapping("/internal/v1/registration")
@RequiredArgsConstructor
@SecurityRequirement(name = "internal")
public class InternalRegistrationController {
    private final RegistrationOrderService orders;

    @GetMapping("/orders/visit-valid")
    public Result<VisitValidView> visitValid(
            @RequestParam Long registrationId,
            @RequestParam Long patientId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate visitDate) {
        return Result.ok(orders.visitValid(registrationId, patientId, visitDate), MDC.get("traceId"));
    }

    @GetMapping("/orders/{registrationId}/summary")
    public Result<RegistrationSummaryView> summary(@PathVariable Long registrationId,
                                                   @RequestParam Long patientId) {
        return Result.ok(orders.summary(registrationId, patientId), MDC.get("traceId"));
    }

    public record CheckInRequest(String remark) {}

    @PostMapping("/orders/{id}/check-in")
    public Result<OrderView> checkIn(@PathVariable Long id,
                                     @RequestHeader(value = "X-Actor-User-Id", required = false) Long actor,
                                     @RequestBody(required = false) CheckInRequest body) {
        return Result.ok(orders.checkInInternal(id, requireActor(actor),
                body == null ? null : body.remark()), MDC.get("traceId"));
    }

    @PostMapping("/orders/{id}/visit-complete")
    public Result<OrderView> visitComplete(@PathVariable Long id,
                                           @RequestHeader(value = "X-Actor-User-Id", required = false) Long actor) {
        return Result.ok(orders.visitCompleteInternal(id, requireActor(actor)), MDC.get("traceId"));
    }

    @GetMapping("/orders")
    public Result<PageResult<OrderView>> list(
            @RequestHeader(value = "X-Actor-User-Id", required = false) Long actor,
            @RequestParam(required = false) Long patientId,
            @RequestParam(required = false) Long doctorId,
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate visitDate,
            @RequestParam(required = false) String orderNo,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String payStatus,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(orders.listOrdersInternal(requireActor(actor), patientId, doctorId,
                departmentId, visitDate, orderNo, status, payStatus, page, size), MDC.get("traceId"));
    }

    private static Long requireActor(Long actor) {
        if (actor == null) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN, "缺少受信操作人上下文");
        return actor;
    }
}
