package org.carelink.yu.registration.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record OrderView(Long registrationId, String orderNo, Long scheduleId, Long slotId,
                        Instant startTime, Instant endTime, Integer queueNo,
                        BigDecimal registrationFee, String payOrderNo, String status, String payStatus,
                        Long patientId, String patientName,
                        Long doctorId, String doctorName,
                        Long departmentId, String departmentName, String roomName, LocalDate visitDate,
                        String registrationLevelName, String sourceType, Long sourceId,
                        String selectionMode, Long previousOrderId, String refundNo,
                        Instant paidAt, Instant refundedAt, Instant checkedInAt,
                        Instant visitFinishedAt, Instant cancelledAt, String cancelReason) {}
