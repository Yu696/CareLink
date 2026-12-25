package org.carelink.yu.patient.dto;

import jakarta.validation.constraints.NotNull;

public record ConfirmRequest(@NotNull Boolean approved) {}
