package com.carelink.li.dto;

import java.util.List;

/**
 * LI-DRUG-04 入参。联合设计只约定了「知识不足时 unchecked=true」，未给出请求字段，
 * 本实现暂定 {"drugIds":["5","7"]}，待与沈组确认后再固化为跨组契约。
 */
public record InteractionCheckRequest(List<String> drugIds) {
}
