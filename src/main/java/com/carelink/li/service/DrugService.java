package com.carelink.li.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugListResponse;
import com.carelink.li.dto.DrugView;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.InteractionItem;
import com.carelink.li.dto.ShortageItem;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.dto.UncheckedPair;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.entity.DrugInteraction;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.DrugInteractionMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 药品目录、批量库存校验、相互作用校验（LI-DRUG-01 ~ LI-DRUG-04）。
 * <p>只读：不预扣、不锁定库存，也不在本类里修改处方或缴费。</p>
 */
@Service
public class DrugService {

    /** 单次批量校验允许的最大条目数，防止异常请求拖垮数据库。 */
    public static final int MAX_BATCH_SIZE = 200;
    private static final int MAX_KEYWORD_LENGTH = 128;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999.999");
    private static final Pattern DRUG_ID_PATTERN = Pattern.compile("[0-9]{1,19}");

    private final DrugInfoMapper drugInfoMapper;
    private final DrugInteractionMapper drugInteractionMapper;

    public DrugService(DrugInfoMapper drugInfoMapper, DrugInteractionMapper drugInteractionMapper) {
        this.drugInfoMapper = drugInfoMapper;
        this.drugInteractionMapper = drugInteractionMapper;
    }

    /**
     * LI-DRUG-01 药品列表。keyword 可选，按名称或编码模糊匹配；只返回 enabled=1 的药品。
     */
    public DrugListResponse listDrugs(String keyword) {
        String kw = normalizeKeyword(keyword);
        LambdaQueryWrapper<DrugInfo> query = Wrappers.<DrugInfo>lambdaQuery()
                .eq(DrugInfo::getEnabled, Boolean.TRUE)
                .orderByAsc(DrugInfo::getDrugName)
                .orderByAsc(DrugInfo::getId);
        if (kw != null) {
            query.and(wrapper -> wrapper.like(DrugInfo::getDrugName, kw)
                    .or().like(DrugInfo::getDrugCode, kw));
        }
        List<DrugView> items = drugInfoMapper.selectList(query).stream()
                .map(DrugService::toView)
                .toList();
        return new DrugListResponse(items);
    }

    /**
     * LI-DRUG-02 单个药品。不存在或已停用均按资源不存在处理，不泄露停用药品。
     */
    public DrugView getDrug(String drugId) {
        long id = parseDrugId(drugId);
        DrugInfo drug = drugInfoMapper.selectById(id);
        if (!isEnabled(drug)) {
            throw new BizException(ErrorCode.NOT_FOUND, "药品不存在或已停用: " + id);
        }
        return toView(drug);
    }

    /**
     * LI-DRUG-03 批量库存校验。同一 drugId 出现多次时按总量校验，避免拆行绕过库存。
     * 只做比较，不锁定、不扣减库存。
     */
    public StockCheckResponse checkStock(StockCheckRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw invalid("items 不能为空");
        }
        if (request.items().size() > MAX_BATCH_SIZE) {
            throw invalid("items 最多 " + MAX_BATCH_SIZE + " 条");
        }

        Map<Long, BigDecimal> requiredByDrug = new LinkedHashMap<Long, BigDecimal>();
        for (StockCheckRequest.Item item : request.items()) {
            if (item == null) {
                throw invalid("items 不能包含空项");
            }
            long drugId = parseDrugId(item.drugId());
            BigDecimal quantity = requirePositiveQuantity(item.drugNumber());
            requiredByDrug.merge(drugId, quantity, BigDecimal::add);
        }

        Map<Long, DrugInfo> drugs = loadEnabledDrugs(requiredByDrug.keySet());
        List<ShortageItem> shortages = new ArrayList<ShortageItem>();
        for (Map.Entry<Long, BigDecimal> entry : requiredByDrug.entrySet()) {
            DrugInfo drug = drugs.get(entry.getKey());
            BigDecimal required = entry.getValue();
            BigDecimal stock = stockOf(drug);
            if (stock.compareTo(required) < 0) {
                shortages.add(new ShortageItem(String.valueOf(drug.getId()), drug.getDrugName(), required, stock));
            }
        }
        return new StockCheckResponse(shortages.isEmpty(), shortages);
    }

    /**
     * LI-DRUG-04 相互作用校验。
     * <p>知识库按药对（drugIdA &lt; drugIdB）记录相互作用，没有「已确认无相互作用」的记录类型，
     * 因此任一所查询药对在启用记录中找不到时，返回 unchecked=true 与 uncheckedPairs，
     * 不能把它解释为「无相互作用」。只命中部分药对时，interactions 仍列出已命中的风险。</p>
     */
    public InteractionCheckResponse checkInteractions(InteractionCheckRequest request) {
        if (request == null || request.drugIds() == null || request.drugIds().isEmpty()) {
            throw invalid("drugIds 不能为空");
        }
        if (request.drugIds().size() > MAX_BATCH_SIZE) {
            throw invalid("drugIds 最多 " + MAX_BATCH_SIZE + " 个");
        }
        Set<Long> ids = new LinkedHashSet<Long>();
        for (String raw : request.drugIds()) {
            ids.add(parseDrugId(raw));
        }
        Map<Long, DrugInfo> drugs = loadEnabledDrugs(ids);
        if (ids.size() < 2) {
            return new InteractionCheckResponse(false, List.of(), List.of());
        }

        List<DrugInteraction> records = drugInteractionMapper.selectList(Wrappers.<DrugInteraction>lambdaQuery()
                .eq(DrugInteraction::getEnabled, Boolean.TRUE)
                .in(DrugInteraction::getDrugIdA, ids)
                .in(DrugInteraction::getDrugIdB, ids));
        Map<String, DrugInteraction> recordByPair = new LinkedHashMap<String, DrugInteraction>();
        if (records != null) {
            for (DrugInteraction record : records) {
                if (record != null && record.getDrugIdA() != null && record.getDrugIdB() != null) {
                    recordByPair.putIfAbsent(pairKey(record.getDrugIdA(), record.getDrugIdB()), record);
                }
            }
        }

        List<Long> orderedIds = new ArrayList<Long>(ids);
        List<InteractionItem> interactions = new ArrayList<InteractionItem>();
        List<UncheckedPair> uncheckedPairs = new ArrayList<UncheckedPair>();
        for (int i = 0; i < orderedIds.size(); i++) {
            for (int j = i + 1; j < orderedIds.size(); j++) {
                long a = Math.min(orderedIds.get(i), orderedIds.get(j));
                long b = Math.max(orderedIds.get(i), orderedIds.get(j));
                DrugInteraction record = recordByPair.get(pairKey(a, b));
                if (record == null) {
                    uncheckedPairs.add(new UncheckedPair(String.valueOf(a), String.valueOf(b)));
                } else {
                    DrugInfo drugA = drugs.get(a);
                    DrugInfo drugB = drugs.get(b);
                    interactions.add(new InteractionItem(String.valueOf(a), drugA.getDrugName(),
                            String.valueOf(b), drugB.getDrugName(), record.getSeverity(), record.getDescription()));
                }
            }
        }
        return new InteractionCheckResponse(!uncheckedPairs.isEmpty(), uncheckedPairs, interactions);
    }

    private Map<Long, DrugInfo> loadEnabledDrugs(Set<Long> ids) {
        List<DrugInfo> drugs = drugInfoMapper.selectByIds(ids);
        Map<Long, DrugInfo> byId = new LinkedHashMap<Long, DrugInfo>();
        if (drugs != null) {
            for (DrugInfo drug : drugs) {
                if (drug != null && drug.getId() != null) {
                    byId.put(drug.getId(), drug);
                }
            }
        }
        for (Long id : ids) {
            DrugInfo drug = byId.get(id);
            if (!isEnabled(drug)) {
                throw new BizException(ErrorCode.NOT_FOUND, "药品不存在或已停用: " + id);
            }
        }
        return byId;
    }

    private static boolean isEnabled(DrugInfo drug) {
        return drug != null && Boolean.TRUE.equals(drug.getEnabled());
    }

    private static BigDecimal stockOf(DrugInfo drug) {
        return drug.getStockQuantity() == null ? BigDecimal.ZERO : drug.getStockQuantity();
    }

    private static String pairKey(long a, long b) {
        return a + ":" + b;
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        String kw = keyword.strip();
        if (kw.isEmpty()) {
            return null;
        }
        if (kw.length() > MAX_KEYWORD_LENGTH) {
            throw invalid("keyword 长度不能超过 " + MAX_KEYWORD_LENGTH);
        }
        return kw;
    }

    private static long parseDrugId(String raw) {
        if (raw == null) {
            throw invalid("drugId 不能为空");
        }
        String value = raw.strip();
        if (!DRUG_ID_PATTERN.matcher(value).matches()) {
            throw invalid("drugId 格式不正确: " + abbreviate(raw));
        }
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw invalid("drugId 必须为正整数: " + abbreviate(raw));
            }
            return id;
        } catch (NumberFormatException e) {
            throw invalid("drugId 格式不正确: " + abbreviate(raw));
        }
    }

    private static BigDecimal requirePositiveQuantity(BigDecimal quantity) {
        if (quantity == null) {
            throw invalid("drugNumber 不能为空");
        }
        if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw invalid("drugNumber 必须大于 0");
        }
        if (quantity.stripTrailingZeros().scale() > 3) {
            throw invalid("drugNumber 最多保留 3 位小数");
        }
        if (quantity.compareTo(MAX_QUANTITY) > 0) {
            throw invalid("drugNumber 超出允许范围");
        }
        return quantity;
    }

    private static BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID, message);
    }

    private static String abbreviate(String raw) {
        String value = Objects.toString(raw, "");
        return value.length() <= 40 ? value : value.substring(0, 40) + "...";
    }

    private static DrugView toView(DrugInfo drug) {
        return new DrugView(
                drug.getId() == null ? null : String.valueOf(drug.getId()),
                drug.getDrugName(),
                drug.getDrugFormat(),
                drug.getDrugPrice(),
                drug.getStockQuantity(),
                drug.getSubstituteGroup(),
                drug.getDrugCode(),
                drug.getDrugUnit(),
                drug.getManufacturer(),
                drug.getStockWarning(),
                drug.getUsageNotice(),
                drug.getEnabled());
    }
}
