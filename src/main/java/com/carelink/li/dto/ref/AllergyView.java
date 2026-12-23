package com.carelink.li.dto.ref;

import java.util.ArrayList;
import java.util.List;

/**
 * 沈组 SH-EMR-01 过敏史只读对象。查询失败不得写成无过敏。
 */
public class AllergyView {

    private String patientId;
    private Integer version;
    private String allergyStatus;
    private List<AllergyItemView> items = new ArrayList<AllergyItemView>();

    public String getPatientId() {
        return patientId;
    }

    public void setPatientId(String patientId) {
        this.patientId = patientId;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public String getAllergyStatus() {
        return allergyStatus;
    }

    public void setAllergyStatus(String allergyStatus) {
        this.allergyStatus = allergyStatus;
    }

    public List<AllergyItemView> getItems() {
        return items;
    }

    public void setItems(List<AllergyItemView> items) {
        this.items = items;
    }
}
