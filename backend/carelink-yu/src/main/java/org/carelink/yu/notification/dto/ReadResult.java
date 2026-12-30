package org.carelink.yu.notification.dto;

import java.time.Instant;

public record ReadResult(Long notificationId, Boolean isRead, Instant readTime) {}
