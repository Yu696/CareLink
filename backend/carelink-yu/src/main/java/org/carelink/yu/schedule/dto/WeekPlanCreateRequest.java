package org.carelink.yu.schedule.dto;

/**
 * S017 创建周计划入参。
 */
public record WeekPlanCreateRequest(
        Long departmentId,
        String weekCode
) {
}
