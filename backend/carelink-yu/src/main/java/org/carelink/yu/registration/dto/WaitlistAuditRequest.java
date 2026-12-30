package org.carelink.yu.registration.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record WaitlistAuditRequest(@NotNull Boolean approved, Long assignedSlotId,
                                   @Size(max = 255) String reason) {}
