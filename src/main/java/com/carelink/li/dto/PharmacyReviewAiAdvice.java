package com.carelink.li.dto;

import java.util.List;

/**
 * AI-002 data.output 中 PHARMACY_REVIEW 场景的建议结构：aiSuggestion ∈ PASS/REJECT/UNCHECKED，
 * aiRemark、warnings[]。AI 建议不是药师决定，不能直接改处方、收费或库存。
 */
public record PharmacyReviewAiAdvice(String aiSuggestion, String aiRemark, List<String> warnings) {
}
