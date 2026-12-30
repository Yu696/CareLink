package org.carelink.yu.schedule.dto;

import java.time.LocalDate;

/**
 * S026 修改草稿排班入参（ScheduleSave + 排班乐观锁 version）。
 */
public record ScheduleUpdateRequest(
        Long doctorId,
        Long roomId,
        Long shiftPeriodId,
        LocalDate workDate,
        Long registrationLevelId,
        Integer slotDurationMinutes,
        Integer capacityPerSlot,
        String remark,
        Integer version
) {
}
