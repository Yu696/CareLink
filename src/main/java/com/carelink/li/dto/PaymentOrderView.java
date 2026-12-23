package com.carelink.li.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * PAY-C02 GET /internal/v1/pay/orders/{payOrderNo} 的 data。
 */
public record PaymentOrderView(String payOrderNo,
                               String bizType,
                               String bizOrderNo,
                               String patientId,
                               BigDecimal amount,
                               BigDecimal paidAmount,
                               BigDecimal refundedAmount,
                               String status,
                               Instant paidAt,
                               String transactionNo,
                               String refundNo) {
}
