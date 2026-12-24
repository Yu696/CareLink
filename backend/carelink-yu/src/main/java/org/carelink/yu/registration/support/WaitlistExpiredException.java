package org.carelink.yu.registration.support;

import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;

/** 候补到期：到期处理需要提交后再返回 42404，因此单独标记异常类型。 */
public class WaitlistExpiredException extends BusinessException {
    public WaitlistExpiredException() {
        super(ErrorCode.WAITLIST_EXPIRED);
    }
}
