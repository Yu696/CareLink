package org.carelink.yu.notification.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.notification.dto.NotificationSendResult;
import org.carelink.yu.notification.dto.SendNotificationRequest;
import org.carelink.yu.notification.service.NotificationService;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/** COM-10：跨组发送站内通知。写请求需携带 Idempotency-Key。 */
@RestController
@RequestMapping("/internal/v1/notifications")
@RequiredArgsConstructor
@SecurityRequirement(name = "internal")
public class InternalNotificationController {
    private final NotificationService notifications;

    @PostMapping
    public Result<NotificationSendResult> send(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SendNotificationRequest input) {
        return Result.ok(notifications.sendIdempotent(idempotencyKey, input), MDC.get("traceId"));
    }
}
