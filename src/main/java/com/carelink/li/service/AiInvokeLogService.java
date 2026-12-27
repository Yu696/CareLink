package com.carelink.li.service;

import com.carelink.li.entity.AiInvokeLog;
import com.carelink.li.mapper.AiInvokeLogMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * 写入 ai_invoke_log。requestSummary 只保存脱敏后的输入。
 */
@Service
public class AiInvokeLogService {

    private final AiInvokeLogMapper logMapper;
    private final ObjectMapper objectMapper;

    public AiInvokeLogService(AiInvokeLogMapper logMapper, ObjectMapper objectMapper) {
        this.logMapper = logMapper;
        this.objectMapper = objectMapper;
    }

    public void write(String scene, String bizId, String requestId, Long registrationId, Long patientId,
                      Object requestSummary, Object responseSummary, boolean success, String errorMessage) {
        AiInvokeLog log = new AiInvokeLog();
        log.setScene(scene);
        log.setBizId(bizId);
        log.setRequestId(requestId);
        log.setRegistrationId(registrationId);
        log.setPatientId(patientId);
        log.setRequestSummary(toJson(requestSummary));
        log.setResponseSummary(toJson(responseSummary));
        log.setSuccess(success);
        log.setErrorMessage(PharmacyRules.truncate(errorMessage, 500));
        log.setCreatedAt(Instant.now());
        logMapper.insert(log);
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }
}
