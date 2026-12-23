package com.carelink.li.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 提交给 AI-002（sceneCode=PHARMACY_REVIEW, schemaVersion=1）的脱敏审方输入。
 * <p>只包含处方行、诊断摘要、过敏摘要和相互作用校验结果；不含姓名、证件号、账号、密钥。</p>
 * <p>联合设计只约定了输入内容类别，以下是本实现的暂定结构，联调时随余组注册的 PHARMACY_REVIEW 模板确认。</p>
 */
public record PharmacyReviewAiInput(String prescriptionNo,
                                    String diagnosis,
                                    List<Item> items,
                                    String allergyStatus,
                                    List<Allergy> allergies,
                                    List<InteractionItem> interactions,
                                    boolean interactionUnchecked,
                                    List<String> warnings) {

    public record Item(String prescriptionItemId,
                       String drugId,
                       String drugName,
                       String drugUsage,
                       BigDecimal drugNumber,
                       BigDecimal drugPrice,
                       BigDecimal amount) {
    }

    public record Allergy(String allergyType,
                          String allergenName,
                          String reaction,
                          String severity,
                          String status) {
    }
}
