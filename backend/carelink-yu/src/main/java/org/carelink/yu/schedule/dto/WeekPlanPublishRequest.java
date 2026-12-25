package org.carelink.yu.schedule.dto;

/**
 * S022 发布周计划入参（乐观锁校验周计划版本）。
 */
public record WeekPlanPublishRequest(
        Integer version
) {
}
