package org.carelink.yu.registration.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record WaitlistCreateRequest(@NotNull Long patientId, @NotNull Long scheduleId,
                                    Long targetSlotId, @NotBlank String type,
                                    @Size(max = 255) String remark) {}
