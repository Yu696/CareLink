package org.carelink.yu.schedule.dto;

/** S029 单个时段停约或恢复入参（status 仅允许 STOPPED 或 OPEN）。 */
public record SlotStatusRequest(
        String status,
        Integer version
) {
}
