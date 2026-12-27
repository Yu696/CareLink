package com.carelink.li.dto;

/**
 * LI-WS-02 分诊入参。联合设计未给出完整字段表，当前按检查分项 ID 定位待分配任务。
 */
public record ExamAssignRequest(String examRequestId) {
}
