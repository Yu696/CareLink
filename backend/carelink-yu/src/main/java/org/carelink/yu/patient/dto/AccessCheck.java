package org.carelink.yu.patient.dto;

public record AccessCheck(boolean allowed, Long patientId, String relationType) {
    public static AccessCheck denied(Long patientId) {
        return new AccessCheck(false, patientId, null);
    }
}
