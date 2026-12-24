package org.carelink.yu.schedule.support;


/**
 * 分页参数归一化：page 默认 1；size 默认 20、上限 100（与公共 PageResult 校验一致）。
 */
public final class PageSupport {

    public static final int DEFAULT_PAGE = 1;
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    private PageSupport() {
    }

    public static int page(Integer page) {
        if (page == null) {
            return DEFAULT_PAGE;
        }
        if (page < 1) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "page 必须大于等于 1");
        }
        return page;
    }

    public static int size(Integer size) {
        if (size == null) {
            return DEFAULT_SIZE;
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "size 取值范围为 1～100");
        }
        return size;
    }
}
