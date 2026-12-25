package com.carelink.li.dto;

/**
 * LI-WS-08 入参（暂定，联合设计未给出字段清单）：只需要处方号，处方/过敏/相互作用信息由服务端重新读取。
 */
public record AiReviewRequest(String prescriptionNo) {
}
