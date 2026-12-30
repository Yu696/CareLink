package org.carelink.yu.patient.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;

public record BatchAccessRequest(@NotBlank String purpose, @NotEmpty List<@Valid Item> items) {
    public record Item(Long patientId, Long registrationId, Long encounterId, Long applicationId) {}
}
