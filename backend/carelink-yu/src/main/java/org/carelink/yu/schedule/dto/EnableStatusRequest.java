package org.carelink.yu.schedule.dto;

/** 启停状态变更通用入参（ENABLED / DISABLED）。 */
public record EnableStatusRequest(
        String status
) {
}
