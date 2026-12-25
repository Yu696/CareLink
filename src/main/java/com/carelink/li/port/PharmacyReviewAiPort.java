package com.carelink.li.port;

import com.carelink.li.dto.PharmacyReviewAiAdvice;
import com.carelink.li.dto.PharmacyReviewAiRequest;

/**
 * 余组公共 AI-002 的结构化审方端口：POST /internal/v1/ai/structured（sceneCode=PHARMACY_REVIEW）。
 * <p>真实适配器负责 service identity 鉴权、超时、把余组错误/超时转换为 BizException；
 * 调用方对返回的 aiSuggestion 做白名单校验，非法/缺失结果降级为 UNCHECKED。</p>
 */
public interface PharmacyReviewAiPort {

    PharmacyReviewAiAdvice analyze(PharmacyReviewAiRequest request);
}
