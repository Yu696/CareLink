package org.carelink.yu.notification.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.notification.dto.*;
import org.carelink.yu.notification.service.NotificationService;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/** MSG-01 ~ MSG-04：当前账号的站内通知。 */
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearer")
public class NotificationController {
    private final NotificationService notifications;

    @GetMapping
    public Result<PageResult<Notice>> list(@RequestParam(required = false) Boolean isRead,
                                           @RequestParam(required = false) String messageType,
                                           @RequestParam(defaultValue = "1") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        return Result.ok(notifications.list(isRead, messageType, page, size), MDC.get("traceId"));
    }

    @GetMapping("/unread-count")
    public Result<UnreadCount> unreadCount() {
        return Result.ok(notifications.unreadCount(), MDC.get("traceId"));
    }

    @PatchMapping("/{id}/read")
    public Result<ReadResult> markRead(@PathVariable Long id) {
        return Result.ok(notifications.markRead(id), MDC.get("traceId"));
    }

    @PatchMapping("/read-all")
    public Result<ReadAllResult> readAll() {
        return Result.ok(notifications.readAll(), MDC.get("traceId"));
    }
}
