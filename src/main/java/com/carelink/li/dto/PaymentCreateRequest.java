package com.carelink.li.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 余组 PAY-C01 POST /internal/v1/pay/orders 请求体（bizType=PRESCRIPTION）。
 */
public record PaymentCreateRequest(String bizType,
                                   String bizOrderNo,
                                   String userId,
                                   String patientId,
                                   String title,
                                   BigDecimal amount,
                                   List<Item> items) {

    public record Item(String sourceId,
                       String itemType,
                       String itemName,
                       BigDecimal unitPrice,
                       BigDecimal quantity,
                       BigDecimal amount) {
    }
}
