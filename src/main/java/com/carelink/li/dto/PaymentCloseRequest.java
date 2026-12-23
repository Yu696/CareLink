package com.carelink.li.dto;

/**
 * PAY-C04 POST /internal/v1/pay/orders/{payOrderNo}/close 请求体（未付缺药关单 reasonCode=OUT_OF_STOCK）。
 */
public record PaymentCloseRequest(String bizType, String bizOrderNo, String reasonCode) {
}
