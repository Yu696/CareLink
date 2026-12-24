package org.carelink.yu.patient.enums;

/** 患者资料访问用途，见 03 服务间公共接口「患者用途与必填组合」。 */
public enum AccessPurpose {
    TRIAGE, REGISTRATION, OUTPATIENT, PRESCRIPTION,
    INPATIENT_APPLICATION, INPATIENT_RECORD, NURSING;

    public static AccessPurpose parse(String value) {
        if (value == null) return null;
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public boolean requiresRelation() {
        return this == TRIAGE || this == REGISTRATION;
    }

    public boolean requiresRegistration() {
        return this == OUTPATIENT || this == PRESCRIPTION;
    }
}
