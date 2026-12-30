package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.enums.SlotStatus;
import org.carelink.yu.schedule.enums.WeekPlanStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * SCH-01 getSlotContext 返回对象（供预约挂号模块查号、占号、候补和加号调用）。
 */
public record SlotContext(
        Long weekPlanId,
        WeekPlanStatus weekPlanStatus,
        Integer weekPlanVersion,
        Long scheduleId,
        ScheduleStatus scheduleStatus,
        Integer scheduleVersion,
        Long slotId,
        SlotStatus slotStatus,
        Integer slotVersion,
        Long departmentId,
        Long doctorId,
        Long roomId,
        String roomName,
        Long shiftPeriodId,
        String shiftPeriodName,
        LocalDate workDate,
        Instant scheduleStartTime,
        Instant scheduleEndTime,
        Instant slotStartTime,
        Instant slotEndTime,
        Long registrationLevelId,
        String registrationLevelName,
        BigDecimal registrationFee,
        int capacity,
        int bookedCount,
        int heldCount,
        int remainingCount,
        boolean available
) {
}
