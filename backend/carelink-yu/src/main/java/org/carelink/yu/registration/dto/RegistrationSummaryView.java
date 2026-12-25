package org.carelink.yu.registration.dto;

import java.time.Instant;
import java.time.LocalDate;

public record RegistrationSummaryView(Long registrationId, Long patientId, Long doctorId,
                                      Long departmentId, LocalDate visitDate,
                                      Instant startTime, Instant endTime, String status) {}
