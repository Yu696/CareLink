package com.carelink.li.dto;

import java.util.List;

/**
 * 待入队处方候选分页结果。
 */
public record PharmacyWaitingCandidatePage(List<PharmacyWaitingCandidateView> items, int page, int size, long total) {

    public PharmacyWaitingCandidatePage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
