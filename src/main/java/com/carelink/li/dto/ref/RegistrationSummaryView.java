package com.carelink.li.dto.ref;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 余组 R035 挂号摘要中与付款账号自动匹配有关的字段。
 * <p>userId 是挂号账号，即下单时已通过患者关系校验的本人或授权代办账号；
 * 余组当前 R035 未返回该字段时保持 null，不能拿 patientId 代替。</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class RegistrationSummaryView {

    private String registrationId;
    private String patientId;
    private String userId;
    private String status;

    public String getRegistrationId() {
        return registrationId;
    }

    public void setRegistrationId(String registrationId) {
        this.registrationId = registrationId;
    }

    public String getPatientId() {
        return patientId;
    }

    public void setPatientId(String patientId) {
        this.patientId = patientId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
