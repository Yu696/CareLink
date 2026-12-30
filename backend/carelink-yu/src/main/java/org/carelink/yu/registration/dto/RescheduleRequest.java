package org.carelink.yu.registration.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RescheduleRequest(@NotNull Long targetScheduleId, @NotNull Long targetSlotId,
                                @Size(max = 255) String reason) {}
