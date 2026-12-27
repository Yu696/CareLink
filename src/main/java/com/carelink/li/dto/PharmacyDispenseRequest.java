package com.carelink.li.dto;

/**
 * LI-WS-11 入参（联合设计 07 已给出字段）： pharmacistId 为余组 doctor.id。
 */
public record PharmacyDispenseRequest(String prescriptionNo, String payOrderNo, String pharmacistId) {
}
