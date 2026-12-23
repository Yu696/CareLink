package com.carelink.li.dto;

import java.math.BigDecimal;

/**
 * 发药明细返回：每条处方行的扣减数量与库存前后值。
 */
public record DispenseItemView(String prescriptionItemId,
                               String drugId,
                               String drugName,
                               BigDecimal quantity,
                               BigDecimal stockBefore,
                               BigDecimal stockAfter) {
}
