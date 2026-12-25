package org.carelink.yu.schedule.dto;

import org.carelink.yu.schedule.enums.ImportStatus;

import java.util.List;

/** S033 / S035 / S037 排班导入记录视图（Import，不暴露内部 fileUrl）。 */
public record ImportView(
        Long importId,
        Long weekPlanId,
        String fileName,
        ImportStatus status,
        int totalRows,
        int successRows,
        int failedRows,
        List<ImportRowError> errors
) {
    public record ImportRowError(int rowNumber, String column, String message) {
    }
}
