package org.carelink.yu.patient.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record BindRequest(
        @NotBlank @Size(max = 32) String patientNo,
        @NotBlank @Pattern(regexp = "SELF|PARENT|CHILD|SPOUSE|OTHER") String relationType) {}
