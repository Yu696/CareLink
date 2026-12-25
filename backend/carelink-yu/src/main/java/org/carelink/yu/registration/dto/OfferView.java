package org.carelink.yu.registration.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record OfferView(Long scheduleId, Long departmentId, String departmentName,
                        Long doctorId, String doctorName, String doctorTitle,
                        String roomName, LocalDate workDate,
                        Long shiftPeriodId, String shiftPeriodName,
                        Long registrationLevelId, String registrationLevelName,
                        BigDecimal registrationFee, List<SlotView> slots) {}
