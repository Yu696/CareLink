package com.carelink.li.dto;

/**
 * PAY-C04 POST /internal/v1/pay/orders/{payOrderNo}/close 请求体（未付缺药关单 reasonCode=OUT_OF_STOCK）。
 * payOrderNo 只用于拼 URL 路径，不放入请求体。
 */
public record PaymentCloseRequest(String payOrderNo, String bizType, String bizOrderNo, String reasonCode) {
}
