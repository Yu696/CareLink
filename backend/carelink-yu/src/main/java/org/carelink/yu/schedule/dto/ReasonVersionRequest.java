package org.carelink.yu.schedule.dto;

/** S023 整周下架、S039 单班停诊通用入参（reason 1～255 字 + 乐观锁 version）。 */
public record ReasonVersionRequest(
        String reason,
        Integer version
) {
}
