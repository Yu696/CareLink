package com.carelink.li.dto;

import java.math.BigDecimal;

/**
 * LI-DRUG-01 / LI-DRUG-02 返回的药品投影。只暴露联合设计约定的字段，库存即当前真实库存，不预扣。
 */
public record DrugView(String drugId,
                       String drugName,
                       String drugFormat,
                       BigDecimal drugPrice,
                       BigDecimal stockQuantity,
                       String substituteGroup) {
}
