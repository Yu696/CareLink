package org.carelink.yu.notification.dto;

import java.time.Instant;
import java.util.List;

public record NotificationSendResult(int acceptedCount, List<Item> items) {
    public record Item(Long userId, Long notificationId, Instant createTime) {}
}
