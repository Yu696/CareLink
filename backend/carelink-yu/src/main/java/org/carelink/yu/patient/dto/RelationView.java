package org.carelink.yu.patient.dto;

import java.time.Instant;

/** 就诊人关系。ACTIVE 返回 patientId/patientNo/patientName；PENDING 只返回脱敏名称、申请时间与申请人信息。 */
public record RelationView(Long relationId, String relationType, String status, Boolean isDefault,
                           Long patientId, String patientNo, String patientName,
                           Long applicantUserId, String applicantName, Instant createTime) {}
