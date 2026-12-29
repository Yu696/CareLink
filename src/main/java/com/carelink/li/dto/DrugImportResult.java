package com.carelink.li.dto;

import java.util.List;

/**
 * 药品 Excel 批量导入结果。
 * <p>任意一行校验失败时 imported=false、createdCount/updatedCount 均为 0，整份文件不写入；
 * 行级错误由 errors 返回，文件级错误（格式、表头、大小、行数）通过业务异常返回。</p>
 */
public record DrugImportResult(int totalRows,
                               int createdCount,
                               int updatedCount,
                               boolean imported,
                               List<DrugImportError> errors) {

    public DrugImportResult {
        errors = errors == null ? List.of() : errors.stream().toList();
    }
}
