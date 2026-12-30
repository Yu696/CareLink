package org.carelink.yu.payment;

/**
 * 付款权限端口：账号必须是该就诊人的本人或已授权代办，且不能是接诊医务人员账号。
 * 由 {@link PatientAccessAdapter} 调用 BASE-02 PatientService.verifyAccess(actor, patientId, purpose) 实现。
 */
public interface PatientAccessPort {
    boolean canPay(long userId, long patientId);
    boolean isSelf(long userId, long patientId);
}
