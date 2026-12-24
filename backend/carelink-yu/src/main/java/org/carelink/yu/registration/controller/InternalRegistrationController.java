package org.carelink.yu.registration.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.registration.dto.RegistrationSummaryView;
import org.carelink.yu.registration.dto.VisitValidView;
import org.carelink.yu.registration.service.RegistrationOrderService;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

/** R026、R035：供受信服务核验有效挂号与读取挂号摘要。 */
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
}
