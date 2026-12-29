package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.mapper.ExamLineMapper.*;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.function.Supplier;

/** 共享分配服务由 AOP 再校验。只在同一 HTTP 请求、同一分项的同步调用链内传递已核验身份。 */
final class ExamDispatchScope {
    private static final String ATTRIBUTE = ExamDispatchScope.class.getName();

    static <T> T forItem(TriageOperator actor, Supplier<T> work) {
        var request = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
        if (request.getAttribute(ATTRIBUTE) != null) throw new BizException(ErrorCode.FORBIDDEN);
        request.setAttribute(ATTRIBUTE, actor);
        try {
            return work.get();
        } finally {
            request.removeAttribute(ATTRIBUTE);
        }
    }

    static Operator resolve(long item, Supplier<Staff> doctor) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
                && attrs.getRequest().getAttribute(ATTRIBUTE) instanceof TriageOperator actor) {
            if (actor.item() != item) throw new BizException(ErrorCode.FORBIDDEN);
            return actor;
        }
        return doctor.get();
    }
}
