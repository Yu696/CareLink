package org.carelink.yu.schedule.dto;

import java.time.LocalTime;

/** S006 / S007 班次模板新增与更新入参（ShiftSave）。 */
public record ShiftSaveRequest(
        String code,
        String name,
        LocalTime startTime,
        LocalTime endTime,
        Boolean crossDay,
        Integer sortOrder,
        String remark
) {
}
