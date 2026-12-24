package org.carelink.yu.registration.support;

/** 导诊组内方法 I002 validateRecommendation 的适配端口。 */
public interface TriageGateway {
    record Validation(boolean valid, String reasonCode, Long resultId, java.time.Instant expiresAt) {
        public Validation(boolean valid, String reasonCode) { this(valid,reasonCode,null,null); }
    }

    Validation validateRecommendation(Long resultId, Long patientId, Long departmentId,
                                      Long recommendedDoctorId, Long actor);
}
