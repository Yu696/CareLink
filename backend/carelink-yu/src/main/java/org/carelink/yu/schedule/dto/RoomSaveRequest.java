package org.carelink.yu.schedule.dto;

/** S002 / S003 诊室新增与更新入参（RoomSave）。 */
public record RoomSaveRequest(
        Long departmentId,
        String code,
        String name,
        String location,
        Integer sortOrder,
        String remark
) {
}
