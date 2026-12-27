package com.carelink.li.dto;

/**
 * PAY-C03 POST /internal/v1/pay/refunds 请求体（缺药整单退款 reasonCode=OUT_OF_STOCK）。
 */
public record PaymentRefundRequest(String payOrderNo,
                                   String bizType,
                                   String bizOrderNo,
                                   String reasonCode,
                                   String reason) {
}
