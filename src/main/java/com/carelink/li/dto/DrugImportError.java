package com.carelink.li.dto;

/**
 * Excel 批量导入时的一条行级校验错误。row 为 Excel 实际行号（从 1 开始）。
 */
public record DrugImportError(int row, String field, String message) {
}
