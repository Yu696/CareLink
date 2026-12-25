package com.carelink.li.dto;

import java.time.Instant;

/**
 * PAY-C04 data：payOrderNo、status=CLOSED、closedAt。
 */
public record PaymentCloseResult(String payOrderNo, String status, Instant closedAt) {
}
