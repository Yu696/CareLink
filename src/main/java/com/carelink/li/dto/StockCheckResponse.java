package com.carelink.li.dto;

import java.util.List;

/**
 * LI-DRUG-03 返回结构：enough 表示全部满足；shortageItems 列出不足的药品。只校验，不锁定库存。
 */
public record StockCheckResponse(boolean enough, List<ShortageItem> shortageItems) {

    public StockCheckResponse {
        shortageItems = shortageItems == null ? List.of() : List.copyOf(shortageItems);
    }
}
