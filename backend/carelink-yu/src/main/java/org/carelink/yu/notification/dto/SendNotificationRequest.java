package org.carelink.yu.notification.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

public record SendNotificationRequest(
        @NotEmpty List<Long> userIds,
        @NotBlank @Size(max = 32) String templateCode,
        Map<String, Object> params,
        @NotBlank @Size(max = 32) String bizType,
        Long bizId) {}
