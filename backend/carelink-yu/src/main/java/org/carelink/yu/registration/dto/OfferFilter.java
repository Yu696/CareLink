package org.carelink.yu.registration.dto;

import java.time.LocalDate;

public record OfferFilter(Long departmentId, Long doctorId, LocalDate startDate, LocalDate endDate,
                          Long registrationLevelId, Boolean availableOnly, Integer page, Integer size) {}
