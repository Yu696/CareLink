package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.SlotStatus;

import java.time.Instant;

/**
 * 预约时段视图（Slot，见 04 文档第 2 节：S028、S029 共用）。
 */
public record SlotView(
        Long slotId,
        Long scheduleId,
        Instant startTime,
        Instant endTime,
        int capacity,
        int bookedCount,
        int heldCount,
        int remainingCount,
        SlotStatus status,
        Integer version
) {
}
