package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.EnableStatus;

/** S001～S004 诊室视图（Room）。 */
public record RoomView(
        Long roomId,
        Long departmentId,
        String code,
        String name,
        String location,
        Integer sortOrder,
        EnableStatus status,
        String remark
) {
}
