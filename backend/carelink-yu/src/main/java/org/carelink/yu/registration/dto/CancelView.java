package org.carelink.yu.registration.dto;

import java.math.BigDecimal;

public record CancelView(Long registrationId, String status, String payStatus,
                         String refundNo, BigDecimal refundAmount) {}
