package com.carelink.li.dto;

import java.math.BigDecimal;

/**
 * PAY-C01 data：payOrderNo、bizType、bizOrderNo、amount、status。
 */
public record PaymentCreateResult(String payOrderNo,
                                  String bizType,
                                  String bizOrderNo,
                                  BigDecimal amount,
                                  String status) {
}
