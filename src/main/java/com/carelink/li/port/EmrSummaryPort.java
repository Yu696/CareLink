package com.carelink.li.port;

import com.carelink.li.dto.ref.EmrSummaryView;

/**
 * 沈组 SH-EMR-02 门诊病历摘要：GET /internal/shen/v1/outpatient-visits/{registrationId}/emr-summary。
 * 查询失败应抛出异常，调用方不得补造病历内容。
 */
public interface EmrSummaryPort {

    EmrSummaryView getSummary(String registrationId);
}
