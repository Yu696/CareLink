package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.EnableStatus;

import java.time.LocalTime;

/** S005～S008 班次模板视图（Shift）。 */
public record ShiftView(
        Long shiftPeriodId,
        String code,
        String name,
        LocalTime startTime,
        LocalTime endTime,
        Boolean crossDay,
        Integer sortOrder,
        EnableStatus status,
        String remark
) {
}
