package com.carelink.li.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * LI-DRUG-03 入参：{"items":[{"drugId":"5","drugNumber":1}]}。
 */
public record StockCheckRequest(List<Item> items) {

    public record Item(String drugId, BigDecimal drugNumber) {
    }
}
