package com.carelink.li.dto;

import java.util.List;

/**
 * LI-WS-06 候药队列返回结构：data.items[]，按沈组签到时间先到先得排序。
 */
public record PharmacyQueueListResponse(List<PharmacyQueueEntryView> items) {

    public PharmacyQueueListResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
