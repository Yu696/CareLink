package com.carelink.li.dto;

import java.util.List;

/**
 * 门诊开方前审核建议。只给门诊医生参考，不保存处方，也不等同于药师最终决定。
 */
public record PrescriptionAdviceResponse(String registrationId,
                                         String patientId,
                                         String doctorId,
                                         String aiSuggestion,
                                         String aiRemark,
                                         List<String> warnings,
                                         String allergyStatus,
                                         boolean allergyFetched,
                                         boolean interactionUnchecked,
                                         boolean stockEnough,
                                         List<ShortageItem> shortageItems) {

    public PrescriptionAdviceResponse {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        shortageItems = shortageItems == null ? List.of() : List.copyOf(shortageItems);
    }
}
