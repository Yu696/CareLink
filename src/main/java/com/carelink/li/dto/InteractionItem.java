package com.carelink.li.dto;

/**
 * 知识库中已记录的一对药品相互作用。drugIdA < drugIdB，名称取药品目录当前值。
 */
public record InteractionItem(String drugIdA,
                              String drugNameA,
                              String drugIdB,
                              String drugNameB,
                              String severity,
                              String description) {
}
