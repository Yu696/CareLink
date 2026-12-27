package com.carelink.li.dto.ref;

import java.math.BigDecimal;

/**
 * 沈组处方明细只读对象。药费明细 sourceId 必须使用 prescriptionItemId。
 */
public class PrescriptionItemView {

    private String prescriptionItemId;
    private String drugId;
    private String drugName;
    private String drugUsage;
    private BigDecimal drugNumber;
    private BigDecimal drugPrice;
    private BigDecimal amount;

    public String getPrescriptionItemId() {
        return prescriptionItemId;
    }

    public void setPrescriptionItemId(String prescriptionItemId) {
        this.prescriptionItemId = prescriptionItemId;
    }

    public String getDrugId() {
        return drugId;
    }

    public void setDrugId(String drugId) {
        this.drugId = drugId;
    }

    public String getDrugName() {
        return drugName;
    }

    public void setDrugName(String drugName) {
        this.drugName = drugName;
    }

    public String getDrugUsage() {
        return drugUsage;
    }

    public void setDrugUsage(String drugUsage) {
        this.drugUsage = drugUsage;
    }

    public BigDecimal getDrugNumber() {
        return drugNumber;
    }

    public void setDrugNumber(BigDecimal drugNumber) {
        this.drugNumber = drugNumber;
    }

    public BigDecimal getDrugPrice() {
        return drugPrice;
    }

    public void setDrugPrice(BigDecimal drugPrice) {
        this.drugPrice = drugPrice;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }
}
