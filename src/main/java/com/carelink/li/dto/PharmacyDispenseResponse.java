package com.carelink.li.dto;

import java.time.Instant;
import java.util.List;

/**
 * LI-WS-11 返回（暂定结构）。
 * <ul>
 *   <li>发药成功：pharmacyStatus=DISPENSED、payStatus=PAID，带 dispenseId/dispensedAt/items；</li>
 *   <li>缺药退回：pharmacyStatus=RETURNED、payStatus=REFUNDED（已付整单退款，带 refundNo）或
 *       CLOSED（未付已关闭），带 shortages 与 returnReason。</li>
 * </ul>
 */
public record PharmacyDispenseResponse(String prescriptionNo,
                                       String pharmacyStatus,
                                       String payStatus,
                                       String payOrderNo,
                                       String dispenseId,
                                       Instant dispensedAt,
                                       String pharmacistId,
                                       List<DispenseItemView> items,
                                       List<PharmacyStatusWriteback.ShortageDetail> shortages,
                                       String refundNo,
                                       String returnReason) {

    public PharmacyDispenseResponse {
        items = items == null ? List.of() : List.copyOf(items);
        shortages = shortages == null ? List.of() : List.copyOf(shortages);
    }
}
