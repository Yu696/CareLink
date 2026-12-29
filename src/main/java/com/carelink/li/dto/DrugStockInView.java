package com.carelink.li.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * 补货成功结果与补货记录列表使用的投影。drugCode、drugName、operatorName 为操作时快照。
 */
public record DrugStockInView(String stockInId,
                              String drugId,
                              String drugCode,
                              String drugName,
                              BigDecimal quantity,
                              BigDecimal stockBefore,
                              BigDecimal stockAfter,
                              String batchNo,
                              LocalDate expiryDate,
                              String remark,
                              String operatorDoctorId,
                              String operatorName,
                              Instant createdAt) {
}
