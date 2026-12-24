package com.carelink.li.dto.ai;

import java.util.List;

public record DiagnosisAiOutput(String diagnosisAdvice, String evidence, List<String> missingFields) {
}
