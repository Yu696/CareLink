package com.carelink.li.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 药房工作站展示的门诊医生处方只读视图。
 * <p>处方主数据和明细来自沈组 SH-RX-06；医生/科室名称是展示信息，缺失时页面回退显示 ID。
 * 不包含付款账号、缴费单或个人敏感字段。</p>
 */
public record OutpatientPrescriptionView(String prescriptionNo,
                                         String doctorId,
                                         String doctorName,
                                         String departmentId,
                                         String departmentName,
                                         String diagnosis,
                                         String pharmacyStatus,
                                         List<Item> items) {

    public record Item(String prescriptionItemId,
                       String drugId,
                       String drugName,
                       String drugUsage,
                       BigDecimal drugNumber,
                       BigDecimal drugPrice,
                       BigDecimal amount) {
    }

    public OutpatientPrescriptionView {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
