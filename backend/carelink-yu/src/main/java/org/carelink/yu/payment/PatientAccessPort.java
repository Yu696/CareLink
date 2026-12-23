package org.carelink.yu.payment;

/**
 * 付款权限端口：账号必须是该就诊人的本人或已授权代办，且不能是接诊医务人员账号。
 * 对应 BASE-02 PatientService.verifyAccess(actor, patientId, purpose)；患者模块交付后替换为调用该公共方法。
 */
public interface PatientAccessPort {
    boolean canPay(long userId, long patientId);
}
