package com.carelink.li.dto.ai;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * DIAGNOSIS 场景 input。results 为已完成检查结果数组。
 */
public record DiagnosisAiInput(List<ResultItem> results,
                               String purpose,
                               String patientSummary,
                               String allergyStatus) {

    public record ResultItem(String name, String value,
                             @JsonInclude(JsonInclude.Include.NON_EMPTY) String reference) {
    }
}
