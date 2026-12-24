package org.carelink.yu.registration.support;

import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.springframework.stereotype.Component;

/**
 * 依赖未交付期间的导诊替身：I002 不可用按契约返回 42504，不伪造有效推荐。
 * TODO 余的 triage 模块交付后替换为真实 I002。
 */
@Component
public class StubTriageGateway implements TriageGateway {
    @Override
    public Validation validateRecommendation(Long resultId, Long patientId, Long departmentId,
                                             Long recommendedDoctorId, Long actor) {
        throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE, "导诊校验暂不可用");
    }
}
