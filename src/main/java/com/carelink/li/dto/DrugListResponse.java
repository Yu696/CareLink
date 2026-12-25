package com.carelink.li.dto;

import java.util.List;

/**
 * LI-DRUG-01 返回结构：data.items[]。接口未声明分页参数，故只返回 items。
 */
public record DrugListResponse(List<DrugView> items) {

    public DrugListResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
