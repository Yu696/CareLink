package org.carelink.yu.registration.dto;

import java.time.Instant;

public record SlotView(Long slotId, Instant startTime, Instant endTime,
                       int remainingCount, boolean available) {}
