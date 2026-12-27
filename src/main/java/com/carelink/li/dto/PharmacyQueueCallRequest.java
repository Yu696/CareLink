package com.carelink.li.dto;

/**
 * LI-WS-07 入参：doctorId 为余组 doctor.id（不是李组 pharmacist.id），叫号时取队列中最早签到的 WAITING 处方。
 */
public record PharmacyQueueCallRequest(String doctorId) {
}
