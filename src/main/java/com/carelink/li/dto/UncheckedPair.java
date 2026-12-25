package com.carelink.li.dto;

/**
 * 知识库中没有记录、无法确认相互作用的一对药品（drugIdA < drugIdB）。
 */
public record UncheckedPair(String drugIdA, String drugIdB) {
}
