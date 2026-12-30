package org.carelink.yu.registration.dto;

import java.time.LocalDate;

public record VisitValidView(boolean valid, Long registrationId, Long patientId, Long doctorId,
                             Long departmentId, LocalDate visitDate, Long slotId, String status) {}
