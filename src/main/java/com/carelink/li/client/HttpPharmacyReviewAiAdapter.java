package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.PharmacyReviewAiAdvice;
import com.carelink.li.dto.PharmacyReviewAiRequest;
import com.carelink.li.port.AiStructuredPort;
import com.carelink.li.port.PharmacyReviewAiPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 把 PHARMACY_REVIEW 场景接到公共 AI-002。
 */
public class HttpPharmacyReviewAiAdapter implements PharmacyReviewAiPort {

    private final AiStructuredPort aiStructuredPort;
    private final ObjectMapper objectMapper;

    public HttpPharmacyReviewAiAdapter(AiStructuredPort aiStructuredPort, ObjectMapper objectMapper) {
        this.aiStructuredPort = aiStructuredPort;
        this.objectMapper = objectMapper;
    }

    @Override
    public PharmacyReviewAiAdvice analyze(PharmacyReviewAiRequest request) {
        JsonNode output = aiStructuredPort.invoke(request.requestId(), request.sceneCode(), request.input());
        try {
            PharmacyReviewAiAdvice advice = objectMapper.treeToValue(output, PharmacyReviewAiAdvice.class);
            if (advice == null) {
                throw new BizException(ErrorCode.UNPROCESSABLE, "公共 AI 审方输出为空");
            }
            List<String> warnings = advice.warnings() == null ? List.of() : new ArrayList<String>(advice.warnings());
            return new PharmacyReviewAiAdvice(advice.aiSuggestion(), advice.aiRemark(), warnings);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNPROCESSABLE, "公共 AI 审方输出无法解析");
        }
    }
}
