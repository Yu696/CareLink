package com.carelink.li.dto;

import java.math.BigDecimal;

/**
 * 药房单药补货请求。quantity 必填且大于 0；batchNo、expiryDate、remark 可选。
 * expiryDate 使用 yyyy-MM-dd 文本，由服务层解析并给出明确的参数错误。
 */
public record DrugStockInRequest(BigDecimal quantity, String batchNo, String expiryDate, String remark) {
}
