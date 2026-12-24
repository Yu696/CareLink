package org.carelink.yu.registration.dto;

import java.time.Instant;

/** REG-02 返回的 Slot 视图。 */
public record SlotState(Long slotId, Long scheduleId, Instant startTime, Instant endTime,
                        Integer capacity, Integer bookedCount, Integer heldCount,
                        Integer remainingCount, String status, Integer version) {}
