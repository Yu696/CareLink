package org.carelink.yu.registration.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.registration.dto.*;
import org.carelink.yu.registration.service.RegistrationOrderService;
import org.carelink.yu.registration.service.RegistrationWaitlistService;
import org.carelink.yu.registration.service.ScheduleQueryService;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** R009、R010、R017 ~ R024、R029 ~ R033。 */
@RestController
@RequestMapping("/api/v1/registration")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearer")
public class RegistrationController {
    private final ScheduleQueryService scheduleQuery;
    private final RegistrationOrderService orders;
    private final RegistrationWaitlistService waitlist;

    @GetMapping("/schedules")
    public Result<PageResult<OfferView>> offers(
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) Long doctorId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) Long registrationLevelId,
            @RequestParam(required = false) Boolean availableOnly,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        var filter = new OfferFilter(departmentId, doctorId, startDate, endDate,
                registrationLevelId, availableOnly, page, size);
        return Result.ok(scheduleQuery.listOffers(filter, SecurityUtils.userId()), MDC.get("traceId"));
    }

    @GetMapping("/schedules/{id}")
    public Result<OfferView> offer(@PathVariable Long id) {
        return Result.ok(scheduleQuery.getOffer(id), MDC.get("traceId"));
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<CreatedOrder> create(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                       @Valid @RequestBody CreateOrderRequest input) {
        return Result.ok(orders.createOrder(input, key), MDC.get("traceId"));
    }

    @PostMapping("/orders/{id}/cancel")
    public Result<CancelView> cancel(@PathVariable Long id,
                                     @RequestBody(required = false) CancelRequest input) {
        return Result.ok(orders.cancelOrder(id, input == null ? null : input.reason()), MDC.get("traceId"));
    }

    @PostMapping("/orders/{id}/reschedule")
    public Result<RescheduleView> reschedule(@PathVariable Long id,
                                             @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                             @Valid @RequestBody RescheduleRequest input) {
        return Result.ok(orders.rescheduleOrder(id, input, key), MDC.get("traceId"));
    }

    @PostMapping("/orders/{id}/check-in")
    public Result<OrderView> checkIn(@PathVariable Long id) {
        return Result.ok(orders.checkIn(id), MDC.get("traceId"));
    }

    @PostMapping("/orders/{id}/visit-complete")
    public Result<OrderView> visitComplete(@PathVariable Long id) {
        return Result.ok(orders.visitComplete(id), MDC.get("traceId"));
    }

    @PostMapping("/orders/{id}/no-show")
    public Result<OrderView> noShow(@PathVariable Long id) {
        return Result.ok(orders.noShow(id), MDC.get("traceId"));
    }

    @GetMapping("/orders/{id}")
    public Result<OrderView> detail(@PathVariable Long id) {
        return Result.ok(orders.getOrder(id), MDC.get("traceId"));
    }

    @GetMapping("/orders")
    public Result<PageResult<OrderView>> list(
            @RequestParam(required = false) Long patientId,
            @RequestParam(required = false) Long doctorId,
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate visitDate,
            @RequestParam(required = false) String orderNo,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String payStatus,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(orders.listOrders(patientId, doctorId, departmentId, visitDate,
                orderNo, status, payStatus, page, size), MDC.get("traceId"));
    }

    @PostMapping("/waitlist")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<WaitView> applyWaitlist(@Valid @RequestBody WaitlistCreateRequest input) {
        return Result.ok(waitlist.apply(input), MDC.get("traceId"));
    }

    @DeleteMapping("/waitlist/{id}")
    public Result<WaitView> cancelWaitlist(@PathVariable Long id) {
        return Result.ok(waitlist.cancel(id), MDC.get("traceId"));
    }

    @GetMapping("/waitlist")
    public Result<PageResult<WaitView>> listWaitlist(
            @RequestParam(required = false) Long patientId,
            @RequestParam(required = false) Long scheduleId,
            @RequestParam(required = false) Long doctorId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(waitlist.list(patientId, scheduleId, doctorId, type, status, page, size),
                MDC.get("traceId"));
    }

    @PostMapping("/waitlist/{id}/accept")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<CreatedOrder> acceptWaitlist(@PathVariable Long id) {
        return Result.ok(waitlist.accept(id), MDC.get("traceId"));
    }

    @PostMapping("/waitlist/{id}/audit")
    public Result<WaitAuditView> auditWaitlist(@PathVariable Long id,
                                               @Valid @RequestBody WaitlistAuditRequest input) {
        return Result.ok(waitlist.audit(id, input), MDC.get("traceId"));
    }
}
