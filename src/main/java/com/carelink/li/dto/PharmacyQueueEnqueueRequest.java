package com.carelink.li.dto;

/**
 * LI-WS-05 入参（暂定，联合设计未给出字段清单）：传沈组处方号，其余信息从 SH-CHK-04 / SH-RX-06 读取。
 */
public record PharmacyQueueEnqueueRequest(String prescriptionNo) {
}
