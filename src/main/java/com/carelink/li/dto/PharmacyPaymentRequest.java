package com.carelink.li.dto;

/**
 * LI-WS-10 入参：处方号 + 付款账号（余组 PAY-C01 会核验本人或有效代办，不允许医护随意指定）。
 */
public record PharmacyPaymentRequest(String prescriptionNo, String payerUserId) {
}
