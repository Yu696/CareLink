package org.carelink.yu.registration.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record CreatedOrder(Long registrationId, String orderNo, Long scheduleId, Long slotId,
                           Instant startTime, Instant endTime, Integer queueNo,
                           BigDecimal registrationFee, String payOrderNo,
                           String status, String payStatus) {}
