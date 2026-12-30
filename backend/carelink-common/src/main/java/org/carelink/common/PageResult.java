package org.carelink.common;

import java.util.List;

public record PageResult<T>(List<T> items, int page, int size, long total) {
    public PageResult {
        if (page < 1 || size < 1 || size > 100 || total < 0) {
            throw new BusinessException(ErrorCode.INVALID);
        }
        items = List.copyOf(items);
    }
}
