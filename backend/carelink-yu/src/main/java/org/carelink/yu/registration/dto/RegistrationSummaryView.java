package org.carelink.yu.registration.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record RegistrationSummaryView(Long registrationId, Long patientId, Long userId, Long doctorId,
                                      Long departmentId, LocalDate visitDate,
                                      Instant startTime, Instant endTime, String status) {}
