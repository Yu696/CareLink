package com.carelink.li.dto.ref;

/**
 * 沈组 SH-CHK-02 返回的检查签到只读对象，本组不建表。
 */
public class ExamCheckInView {

    private String examRequestId;
    private String registrationId;
    private String checkInStatus;
    private String checkedInAt;
    private String payStatus;
    private String examState;

    public String getExamRequestId() {
        return examRequestId;
    }

    public void setExamRequestId(String examRequestId) {
        this.examRequestId = examRequestId;
    }

    public String getRegistrationId() {
        return registrationId;
    }

    public void setRegistrationId(String registrationId) {
        this.registrationId = registrationId;
    }

    public String getCheckInStatus() {
        return checkInStatus;
    }

    public void setCheckInStatus(String checkInStatus) {
        this.checkInStatus = checkInStatus;
    }

    public String getCheckedInAt() {
        return checkedInAt;
    }

    public void setCheckedInAt(String checkedInAt) {
        this.checkedInAt = checkedInAt;
    }

    public String getPayStatus() {
        return payStatus;
    }

    public void setPayStatus(String payStatus) {
        this.payStatus = payStatus;
    }

    public String getExamState() {
        return examState;
    }

    public void setExamState(String examState) {
        this.examState = examState;
    }
}
