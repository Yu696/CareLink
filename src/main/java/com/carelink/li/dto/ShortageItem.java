package com.carelink.li.dto;

import java.math.BigDecimal;

/**
 * 库存不足项。drugNumber 为本次所需总量，stockQuantity 为当前真实库存。
 */
public record ShortageItem(String drugId,
                           String drugName,
                           BigDecimal drugNumber,
                           BigDecimal stockQuantity) {
}
