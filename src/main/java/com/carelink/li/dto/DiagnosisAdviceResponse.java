package com.carelink.li.dto;

/**
 * LI-AI-01 返回。AI 诊断只供门诊医生参考，不写病历、不生成正式处方。
 */
public record DiagnosisAdviceResponse(String adviceId,
                                      String examOrderId,
                                      String diagnosisAdvice,
                                      String evidence,
                                      String allergyStatus,
                                      String status) {
}
