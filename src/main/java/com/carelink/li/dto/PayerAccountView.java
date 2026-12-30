package com.carelink.li.dto;

/**
 * 药费单付款账号自动匹配结果。
 *
 * @param payerUserId 可直接提交给余组的账号 ID；无法自动匹配时为 null
 * @param source      PRESCRIPTION（处方已记录付款账号）或 REGISTRATION（挂号账号）
 * @param available   是否已匹配到可用账号
 */
public record PayerAccountView(String prescriptionNo, String payerUserId, String source, boolean available) {
}
