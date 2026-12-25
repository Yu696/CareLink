package com.carelink.li.dto;

import java.util.List;

/**
 * LI-DRUG-04 返回结构。
 * <p>unchecked=true 表示至少有一对药品在知识库中没有记录，不能据此得出「无相互作用」的结论；
 * uncheckedPairs 指出这些药对。interactions 只列出知识库已命中并启用的记录。
 * unchecked=false 且 interactions 为空，才表示所有药对均已覆盖且未发现相互作用。</p>
 */
public record InteractionCheckResponse(boolean unchecked,
                                       List<UncheckedPair> uncheckedPairs,
                                       List<InteractionItem> interactions) {

    public InteractionCheckResponse {
        uncheckedPairs = uncheckedPairs == null ? List.of() : List.copyOf(uncheckedPairs);
        interactions = interactions == null ? List.of() : List.copyOf(interactions);
    }
}
