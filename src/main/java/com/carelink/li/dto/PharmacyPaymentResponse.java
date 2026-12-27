package com.carelink.li.dto;

/**
 * LI-WS-10 返回：prescriptionNo、payOrderNo、payStatus（余组 PAY-C01 的外对状态）。
 */
public record PharmacyPaymentResponse(String prescriptionNo, String payOrderNo, String payStatus) {
}
