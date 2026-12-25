package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ref.PrescriptionItemView;
import com.carelink.li.dto.ref.PrescriptionView;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 药房审方/缴费/发药共用的入参解析与处方快照规则。
 */
public final class PharmacyRules {

    public static final String STATUS_CONFIRMED = "CONFIRMED";
    public static final String STATUS_CHECKED_IN = "CHECKED_IN";
    public static final String STATUS_CALLED = "CALLED";
    public static final String STATUS_REVIEWED = "REVIEWED";
    public static final String STATUS_WAIT_PAY = "WAIT_PAY";
    public static final String STATUS_DISPENSED = "DISPENSED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_RETURNED = "RETURNED";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String STATUS_REFUNDED = "REFUNDED";
    public static final String STATUS_CLOSED = "CLOSED";
    public static final String PAY_STATUS_PAID = "PAID";
    public static final String PAY_STATUS_PENDING = "PENDING_PAYMENT";
    public static final String BIZ_TYPE_PRESCRIPTION = "PRESCRIPTION";
    public static final String ITEM_TYPE_DRUG_FEE = "DRUG_FEE";
    public static final String REASON_OUT_OF_STOCK = "OUT_OF_STOCK";
    public static final String AI_SCENE_PHARMACY_REVIEW = "PHARMACY_REVIEW";
    public static final String AI_SCHEMA_VERSION = "1";
    public static final String ALLERGY_PURPOSE_PHARMACY_REVIEW = "PHARMACY_REVIEW";
    public static final int MAX_PRESCRIPTION_NO_LENGTH = 32;
    public static final int MAX_REMARK_LENGTH = 500;

    private static final Pattern ID_PATTERN = Pattern.compile("[0-9]{1,19}");
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999.999");

    private PharmacyRules() {
    }

    /** 处方快照行（价格金额由沈组 SH-RX-06 快照计算，金额按行四舍五入到分）。 */
    public record RxItem(long prescriptionItemId,
                         long drugId,
                         String drugName,
                         String drugUsage,
                         BigDecimal drugNumber,
                         BigDecimal drugPrice,
                         BigDecimal amount) {
    }

    public static String requirePrescriptionNo(String raw) {
        return requireText(raw, "prescriptionNo", MAX_PRESCRIPTION_NO_LENGTH);
    }

    /** 入参文本字段：去空白后非空且不超过 maxLength，失败为 400。 */
    public static String requireText(String raw, String field, int maxLength) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.INVALID, field + " 不能为空");
        }
        String value = raw.strip();
        if (value.length() > maxLength) {
            throw new BizException(ErrorCode.INVALID, field + " 长度不能超过 " + maxLength);
        }
        return value;
    }

    /** 入参正整数 ID（字符串）：失败为 400。 */
    public static long parseRequestId(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.INVALID, field + " 不能为空");
        }
        String value = raw.strip();
        if (!ID_PATTERN.matcher(value).matches()) {
            throw new BizException(ErrorCode.INVALID, field + " 格式不正确");
        }
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw new BizException(ErrorCode.INVALID, field + " 必须为正整数");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID, field + " 格式不正确");
        }
    }

    /** 沈组 SH-RX-06 返回的 ID 字段：无效视为上游数据异常（503）。 */
    public static long parseUpstreamLong(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方数据缺少有效的 " + field);
        }
        try {
            long value = Long.parseLong(raw.strip());
            if (value <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方数据缺少有效的 " + field);
        }
    }

    /** 沈组签到时间必须为带偏移的 ISO 8601。 */
    public static Instant parseUpstreamInstant(String text) {
        if (text == null || text.isBlank()) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组返回的签到时间 checkedInAt 缺失");
        }
        try {
            return OffsetDateTime.parse(text.strip()).toInstant();
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组返回的签到时间 checkedInAt 格式不合法");
        }
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    public static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    /** 字符串化的关联 ID 数值相等（容许前导零）。 */
    public static boolean sameId(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        if (left.strip().equals(right.strip())) {
            return true;
        }
        try {
            return Long.parseLong(left.strip()) == Long.parseLong(right.strip());
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * 解析 SH-RX-06 的处方行快照：
     * 每行包含 prescriptionItemId（处方行 ID，不是 drugId）、drugId、drugName、drugNumber、drugPrice、amount；
     * amount 按 unitPrice(2 位) × drugNumber 四舍五入到分计算（PAY-C01 要求按行四舍五入至分后合计）。
     */
    public static List<RxItem> parseRxItems(PrescriptionView prescription) {
        if (prescription == null || prescription.getItems() == null || prescription.getItems().isEmpty()) {
            return List.of();
        }
        List<RxItem> result = new ArrayList<RxItem>();
        for (PrescriptionItemView item : prescription.getItems()) {
            if (item == null) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方明细包含空项");
            }
            long prescriptionItemId = parseUpstreamLong(item.getPrescriptionItemId(), "prescriptionItemId");
            long drugId = parseUpstreamLong(item.getDrugId(), "drugId");
            if (item.getDrugName() == null || item.getDrugName().isBlank()) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方明细缺少药品名称");
            }
            BigDecimal quantity = item.getDrugNumber();
            if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0
                    || quantity.compareTo(MAX_QUANTITY) > 0 || quantity.stripTrailingZeros().scale() > 3) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方明细的 drugNumber 不合法");
            }
            BigDecimal price = item.getDrugPrice();
            if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
                throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方明细的 drugPrice 不合法");
            }
            BigDecimal unitPrice = price.setScale(2, RoundingMode.HALF_UP);
            BigDecimal amount = unitPrice.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
            result.add(new RxItem(prescriptionItemId, drugId, item.getDrugName().strip(), item.getDrugUsage(),
                    quantity, unitPrice, amount));
        }
        return result;
    }

    public static BigDecimal totalAmount(List<RxItem> items) {
        BigDecimal total = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (RxItem item : items) {
            total = total.add(item.amount());
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }
}
