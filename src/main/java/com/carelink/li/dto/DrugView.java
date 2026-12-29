package com.carelink.li.dto;

import java.math.BigDecimal;

/**
 * LI-DRUG-01 / LI-DRUG-02 返回的药品投影。库存即当前真实库存，不预扣。
 * 除联合设计约定的字段外，补充药品编码、单位、厂家、库存预警、用药提示和启用状态，
 * 供药房药品页在导入后完整展示维护字段。
 */
public record DrugView(String drugId,
                       String drugName,
                       String drugFormat,
                       BigDecimal drugPrice,
                       BigDecimal stockQuantity,
                       String substituteGroup,
                       String drugCode,
                       String drugUnit,
                       String manufacturer,
                       BigDecimal stockWarning,
                       String usageNotice,
                       Boolean enabled) {
}
