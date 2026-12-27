package com.carelink.li.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 提交给 AI-002（sceneCode=PHARMACY_REVIEW, schemaVersion=1）的脱敏审方输入。
 * 字段按余组联调答复：items 为处方行；diagnoses、allergyStatus、interactions 与 items 同级。
 * 已检查且无相互作用传空数组；未检查则省略 interactions。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PharmacyReviewAiInput(List<Item> items,
                                    List<String> diagnoses,
                                    String allergyStatus,
                                    List<String> interactions) {

    public record Item(String drugName, String dose, String frequency, String route) {
    }
}
