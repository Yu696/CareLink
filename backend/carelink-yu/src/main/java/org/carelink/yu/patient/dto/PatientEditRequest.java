package org.carelink.yu.patient.dto;

import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record PatientEditRequest(
        @Size(max = 20) String phone,
        @Size(max = 255) String address,
        @Size(max = 50) String emergencyContact,
        @Size(max = 20) String emergencyPhone,
        @Pattern(regexp = "EMPLOYEE_MI|RESIDENT_MI|SELF_PAY|COMMERCIAL|CROSS_PROVINCE") String insuranceType,
        @Size(max = 50) String patientName,
        @PastOrPresent LocalDate birthDate,
        @Pattern(regexp = "MALE|FEMALE|UNKNOWN") String gender) {

    public boolean empty() {
        return phone == null && address == null && emergencyContact == null && emergencyPhone == null
                && insuranceType == null && patientName == null && birthDate == null && gender == null;
    }

    public boolean hasIdentityFields() {
        return patientName != null || birthDate != null || gender != null;
    }

    @Override
    public String toString() {
        return "PatientEditRequest[redacted]";
    }
}
