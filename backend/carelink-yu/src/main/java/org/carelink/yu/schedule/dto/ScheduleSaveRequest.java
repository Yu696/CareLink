package org.carelink.yu.schedule.dto;

import java.time.LocalDate;

/**
 * S020 手排班次入参（ScheduleSave，见 04 文档第 2 节）。
 */
public record ScheduleSaveRequest(
        Long doctorId,
        Long roomId,
        Long shiftPeriodId,
        LocalDate workDate,
        Long registrationLevelId,
        Integer slotDurationMinutes,
        Integer capacityPerSlot,
        String remark
) {
}
