package com.carelink.li.dto;

/**
 * LI-WS-02 分诊结果。equipmentRef 为本次请求使用的设备代号，equipmentId 为本组仪器主键。
 */
public record ExamAssignResponse(String examRequestId,
                                 String examOrderId,
                                 String equipmentId,
                                 String equipmentRef,
                                 String assignReason,
                                 String examState,
                                 boolean aiUsed) {
}
