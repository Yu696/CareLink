package com.carelink.li.dto.ref;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 沈组补充分页接口 GET /internal/shen/v1/pharmacy-check-ins 的返回对象。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PharmacyCheckInPage(List<PharmacyCheckInView> items, int page, int size, long total) {

    public PharmacyCheckInPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
