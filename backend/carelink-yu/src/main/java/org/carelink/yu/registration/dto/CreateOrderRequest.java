package org.carelink.yu.registration.dto;

import jakarta.validation.constraints.NotNull;

public record CreateOrderRequest(@NotNull Long patientId, @NotNull Long scheduleId, @NotNull Long slotId,
                                 String sourceType, Long sourceId, String selectionMode,
                                 Long recommendedDoctorId) {}
