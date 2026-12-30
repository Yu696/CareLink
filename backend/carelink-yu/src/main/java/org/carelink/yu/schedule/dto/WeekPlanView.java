package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.WeekPlanSourceType;
import org.carelink.yu.schedule.enums.WeekPlanStatus;

import java.time.LocalDate;

/**
 * 周计划视图（Plan，见 04 文档第 2 节）。
 */
public record WeekPlanView(
        Long weekPlanId,
        Long departmentId,
        String weekCode,
        Integer revision,
        LocalDate startDate,
        LocalDate endDate,
        WeekPlanStatus status,
        WeekPlanSourceType sourceType,
        Integer version,
        int scheduleCount,
        int totalCapacity,
        int bookedCount,
        int heldCount,
        int remainingCount
) {
}
