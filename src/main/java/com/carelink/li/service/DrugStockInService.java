package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugStockInPage;
import com.carelink.li.dto.DrugStockInRequest;
import com.carelink.li.dto.DrugStockInView;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.entity.DrugStockIn;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.DrugStockInMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 药房单药补货（手工入库），只增加当前库存并记录补货流水。
 * <p>不包含采购、供应商、采购单、审批、付款或退货流程；后续采购到货可复用同一库存写入能力。
 * 库存更新与流水写入在同一事务内，先锁定药品行再按最新库存累加；幂等键由
 * {@link IdempotencyService#executeClaimed} 在同一事务中先占用，避免重复提交或并发重复加库存。</p>
 */
@Service
public class DrugStockInService {

    public static final String ACTION_STOCK_IN = "LI-DRUG-STOCK-IN";
    public static final int MAX_PAGE_SIZE = 100;
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal MAX_STOCK = new BigDecimal("999999999.999");
    private static final Pattern DRUG_ID_PATTERN = Pattern.compile("[0-9]{1,19}");

    /**
     * 补货请求指纹。数量使用去除尾零后的普通十进制文本，保证 1 与 1.000 的语义一致。
     */
    public record StockInFingerprint(String drugId, String quantity, String batchNo,
                                     String expiryDate, String remark) {
    }

    private record NormalizedInput(BigDecimal quantity, String batchNo, LocalDate expiryDate, String remark) {
    }

    private final DrugInfoMapper drugInfoMapper;
    private final DrugStockInMapper stockInMapper;
    private final IdempotencyService idempotencyService;

    public DrugStockInService(DrugInfoMapper drugInfoMapper, DrugStockInMapper stockInMapper,
                              IdempotencyService idempotencyService) {
        this.drugInfoMapper = drugInfoMapper;
        this.stockInMapper = stockInMapper;
        this.idempotencyService = idempotencyService;
    }

    /**
     * 单药补货。操作人必须由药房登录会话解析后传入；请求体不能自报 operatorId。
     *
     * @param operatorDoctorId 当前登录药师在余组的 doctorId
     * @param operatorName     当前登录药师姓名快照
     * @param idempotencyKey   请求头 Idempotency-Key，1～64 字符
     * @param rawDrugId        路径中的药品 ID
     * @param request          补货数量与可选的批号、有效期、备注
     */
    @Transactional
    public DrugStockInView stockIn(long operatorDoctorId, String operatorName, String idempotencyKey,
                                   String rawDrugId, DrugStockInRequest request) {
        if (operatorDoctorId <= 0) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "当前登录药师信息无效，请重新登录");
        }
        long drugId = parseId(rawDrugId, "drugId");
        NormalizedInput input = normalize(request);
        String operator = normalizeOperatorName(operatorName, operatorDoctorId);
        StockInFingerprint fingerprint = new StockInFingerprint(String.valueOf(drugId),
                input.quantity().toPlainString(), input.batchNo(),
                input.expiryDate() == null ? null : input.expiryDate().toString(), input.remark());
        return idempotencyService.executeClaimed(String.valueOf(operatorDoctorId), ACTION_STOCK_IN,
                idempotencyKey, fingerprint, DrugStockInView.class,
                () -> applyStockIn(drugId, operatorDoctorId, operator, input));
    }

    /**
     * 补货记录分页查询，支持按药品过滤；按补货时间倒序。
     */
    @Transactional(readOnly = true)
    public DrugStockInPage list(String rawDrugId, int page, int size) {
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw invalid("page 必须为正数，size 范围为 1～" + MAX_PAGE_SIZE);
        }
        Long drugId = rawDrugId == null || rawDrugId.isBlank() ? null : parseId(rawDrugId, "drugId");
        var countQuery = Wrappers.<DrugStockIn>query().eq(drugId != null, "drug_id", drugId);
        Long count = stockInMapper.selectCount(countQuery);
        long total = count == null ? 0L : count;
        if (total == 0L) {
            return new DrugStockInPage(List.of(), page, size, 0L);
        }
        long offset = (page - 1L) * size;
        if (offset >= total) {
            return new DrugStockInPage(List.of(), page, size, total);
        }
        List<DrugStockIn> rows = stockInMapper.selectList(Wrappers.<DrugStockIn>query()
                .eq(drugId != null, "drug_id", drugId)
                .orderByDesc("created_at")
                .orderByDesc("id")
                .last("LIMIT " + size + " OFFSET " + offset));
        return new DrugStockInPage(rows == null ? List.of() : rows.stream().map(DrugStockInService::toView).toList(),
                page, size, total);
    }

    private DrugStockInView applyStockIn(long drugId, long operatorDoctorId, String operator,
                                          NormalizedInput input) {
        DrugInfo drug = drugInfoMapper.lockById(drugId);
        if (drug == null || !Boolean.TRUE.equals(drug.getEnabled())) {
            throw new BizException(ErrorCode.NOT_FOUND, "药品不存在或已停用: " + drugId);
        }
        BigDecimal before = drug.getStockQuantity() == null ? ZERO : drug.getStockQuantity();
        BigDecimal after = before.add(input.quantity());
        if (after.compareTo(MAX_STOCK) > 0) {
            throw invalid("补货后库存超出允许范围");
        }
        int updated = drugInfoMapper.update(null, Wrappers.<DrugInfo>update()
                .eq("id", drugId)
                .set("stock_quantity", after));
        if (updated != 1) {
            throw new BizException(ErrorCode.CONFLICT, "库存更新未生效，请重试");
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        DrugStockIn row = new DrugStockIn();
        row.setDrugId(drugId);
        row.setDrugCode(drug.getDrugCode());
        row.setDrugName(drug.getDrugName());
        row.setQuantity(input.quantity());
        row.setStockBefore(before);
        row.setStockAfter(after);
        row.setBatchNo(input.batchNo());
        row.setExpiryDate(input.expiryDate());
        row.setRemark(input.remark());
        // 操作人由登录会话传入，不使用路径中的 drugId。
        row.setOperatorDoctorId(operatorDoctorId);
        row.setOperatorName(operator);
        row.setCreatedAt(now);
        if (stockInMapper.insert(row) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "补货记录写入未生效，请重试");
        }
        return toView(row);
    }

    private static NormalizedInput normalize(DrugStockInRequest request) {
        if (request == null) {
            throw invalid("补货信息不能为空");
        }
        BigDecimal quantity = normalizeQuantity(request.quantity());
        String batchNo = optionalText(request.batchNo(), "批号", 64);
        LocalDate expiryDate = null;
        if (request.expiryDate() != null && !request.expiryDate().isBlank()) {
            try {
                expiryDate = LocalDate.parse(request.expiryDate().strip());
            } catch (DateTimeParseException e) {
                throw invalid("有效期格式应为 yyyy-MM-dd");
            }
        }
        String remark = optionalText(request.remark(), "备注", 255);
        return new NormalizedInput(quantity, batchNo, expiryDate, remark);
    }

    private static BigDecimal normalizeQuantity(BigDecimal raw) {
        if (raw == null) {
            throw invalid("补货数量不能为空");
        }
        if (raw.compareTo(ZERO) <= 0) {
            throw invalid("补货数量必须大于 0");
        }
        BigDecimal quantity = raw.stripTrailingZeros();
        if (quantity.scale() > 3) {
            throw invalid("补货数量最多保留 3 位小数");
        }
        if (quantity.compareTo(MAX_STOCK) > 0) {
            throw invalid("补货数量超出允许范围");
        }
        return quantity.scale() < 0 ? quantity.setScale(0) : quantity;
    }

    private static String optionalText(String raw, String label, int maxLength) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        if (value.isEmpty()) {
            return null;
        }
        if (value.codePointCount(0, value.length()) > maxLength) {
            throw invalid(label + "不能超过 " + maxLength + " 个字符");
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw invalid(label + "不能包含控制字符");
        }
        return value;
    }

    private static String normalizeOperatorName(String raw, long operatorDoctorId) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty()) {
            value = String.valueOf(operatorDoctorId);
        }
        int codePoints = value.codePointCount(0, value.length());
        if (codePoints > 128) {
            value = value.substring(0, value.offsetByCodePoints(0, 128));
        }
        return value;
    }

    private static long parseId(String raw, String field) {
        if (raw == null) {
            throw invalid(field + " 不能为空");
        }
        String value = raw.strip();
        if (!DRUG_ID_PATTERN.matcher(value).matches()) {
            throw invalid(field + " 格式不正确");
        }
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw invalid(field + " 必须为正整数");
            }
            return id;
        } catch (NumberFormatException e) {
            throw invalid(field + " 格式不正确");
        }
    }

    private static DrugStockInView toView(DrugStockIn row) {
        return new DrugStockInView(
                row.getId() == null ? null : String.valueOf(row.getId()),
                row.getDrugId() == null ? null : String.valueOf(row.getDrugId()),
                row.getDrugCode(),
                row.getDrugName(),
                row.getQuantity(),
                row.getStockBefore(),
                row.getStockAfter(),
                row.getBatchNo(),
                row.getExpiryDate(),
                row.getRemark(),
                row.getOperatorDoctorId() == null ? null : String.valueOf(row.getOperatorDoctorId()),
                row.getOperatorName(),
                row.getCreatedAt());
    }

    private static BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID, message);
    }
}
