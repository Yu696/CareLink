package com.carelink.li.dto;

import java.util.List;

/**
 * 药房补货记录分页结果，按补货时间倒序。
 */
public record DrugStockInPage(List<DrugStockInView> items, int page, int size, long total) {

    public DrugStockInPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
