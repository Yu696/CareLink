package com.carelink.li.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 李组回写沈组 SH-RX-07 的药房状态载荷（POST /internal/shen/v1/prescriptions/{prescriptionNo}/pharmacy-status）。
 * <p>字段按联合设计 07 的示例与说明整理：REJECTED/RETURNED 必填 returnReason；RETURNED 必带 shortages；
 * WAIT_PAY 必填 payerUserId/payOrderNo/payStatus；DISPENSED 必带 dispensedAt 与已付凭据
 * （本实现传 payOrderNo/payStatus=PAID，并附带支付流水 transactionNo）。</p>
 * <p>未赋值的可选字段为 null，由序列化时显式输出为 null；是否允许附加字段需联调时与沈组确认。</p>
 */
public record PharmacyStatusWriteback(String pharmacyStatus,
                                      String payOrderNo,
                                      String payStatus,
                                      String payerUserId,
                                      String pharmacistId,
                                      String reviewResult,
                                      String reviewRemark,
                                      String returnReason,
                                      Instant checkInTime,
                                      Instant callTime,
                                      Instant dispensedAt,
                                      String refundNo,
                                      String transactionNo,
                                      List<ShortageDetail> shortages) {

    public record ShortageDetail(String prescriptionItemId,
                                 String drugId,
                                 BigDecimal requiredQuantity,
                                 BigDecimal stockQuantity) {
    }
}
