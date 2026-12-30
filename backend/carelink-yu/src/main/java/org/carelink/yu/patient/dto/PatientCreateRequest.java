package org.carelink.yu.patient.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record PatientCreateRequest(
        @NotBlank @Size(max = 50) String patientName,
        @NotBlank @Pattern(regexp = "MALE|FEMALE|UNKNOWN") String gender,
        @PastOrPresent LocalDate birthDate,
        @Size(max = 512) String idCard,
        @Size(max = 20) String phone,
        @Size(max = 255) String address,
        @Size(max = 50) String emergencyContact,
        @Size(max = 20) String emergencyPhone,
        @Pattern(regexp = "EMPLOYEE_MI|RESIDENT_MI|SELF_PAY|COMMERCIAL|CROSS_PROVINCE") String insuranceType,
        @NotBlank @Pattern(regexp = "SELF|PARENT|CHILD|SPOUSE|OTHER") String relationType,
        Long userId) {

    @Override
    public String toString() {
        return "PatientCreateRequest[redacted]";
    }
}
