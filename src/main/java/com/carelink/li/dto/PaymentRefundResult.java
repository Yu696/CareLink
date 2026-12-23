package com.carelink.li.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * PAY-C03 data：refundNo、payOrderNo、refundAmount、refundedAt、status=SUCCESS。
 */
public record PaymentRefundResult(String refundNo,
                                  String payOrderNo,
                                  BigDecimal refundAmount,
                                  Instant refundedAt,
                                  String status) {
}
