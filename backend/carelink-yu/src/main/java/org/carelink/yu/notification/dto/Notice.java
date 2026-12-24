package org.carelink.yu.notification.dto;

import java.time.Instant;

public record Notice(Long notificationId, String title, String content, String messageType,
                     String bizType, Long bizId, Boolean isRead, Instant readTime,
                     Instant createTime, String payOrderNo) {}
