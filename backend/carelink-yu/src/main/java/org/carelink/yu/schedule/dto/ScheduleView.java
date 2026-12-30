package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.ScheduleStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * 排班视图（ScheduleView，见 04 文档第 2 节）。
 */
public record ScheduleView(
        Long scheduleId,
        Long weekPlanId,
        Long departmentId,
        String departmentName,
        Long doctorId,
        String doctorName,
        Long roomId,
        String roomName,
        Long shiftPeriodId,
        String shiftPeriodName,
        LocalDate workDate,
        Instant startTime,
        Instant endTime,
        Long registrationLevelId,
        String registrationLevelName,
        BigDecimal registrationFee,
        Integer slotDurationMinutes,
        Integer capacityPerSlot,
        ScheduleStatus status,
        Integer version,
        int totalCapacity,
        int bookedCount,
        int heldCount,
        int remainingCount,
        String remark
) {
}
