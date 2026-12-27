package com.carelink.li.dto;

/**
 * LI-WS-09 入参（联合设计 07 已给出字段）：最终决定只能由药师作出。
 */
public record ReviewDecisionRequest(String prescriptionNo,
                                    String pharmacistId,
                                    String finalDecision,
                                    String finalRemark) {
}
