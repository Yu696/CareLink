package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.MedicalTechnologyPage;
import com.carelink.li.dto.MedicalTechnologyView;
import com.carelink.li.dto.MedicalTechnologyView.UnavailableReason;
import com.carelink.li.entity.MedicalTechnology;
import com.carelink.li.mapper.MedicalTechnologyMapper;
import com.carelink.li.mapper.TechEquipmentRelMapper;
import com.carelink.li.mapper.TechEquipmentRelMapper.EquipmentCount;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class MedicalTechnologyService {
    private final MedicalTechnologyMapper technologies;
    private final TechEquipmentRelMapper relations;

    public MedicalTechnologyService(MedicalTechnologyMapper technologies, TechEquipmentRelMapper relations) {
        this.technologies = technologies;
        this.relations = relations;
    }

    public MedicalTechnologyPage list(String techType, String keyword, boolean enabled, int page, int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw new BizException(ErrorCode.INVALID, "page 必须为正数，size 范围为 1～100");
        }
        if (techType != null && !techType.equals("CHECK") && !techType.equals("INSPECTION")) {
            throw new BizException(ErrorCode.INVALID, "techType 只能是 CHECK 或 INSPECTION");
        }
        String term = keyword == null || keyword.isBlank() ? null : keyword.strip();
        long total = technologies.countCatalog(techType, term, enabled);
        long offset = (page - 1L) * size;
        if (offset >= total) {
            return new MedicalTechnologyPage(List.of(), page, size, total);
        }
        var rows = technologies.findPage(techType, term, enabled, offset, size);
        return new MedicalTechnologyPage(toViews(rows), page, size, total);
    }

    public MedicalTechnologyView get(long id) {
        if (id <= 0) {
            throw new BizException(ErrorCode.INVALID, "medicalTechnologyId 必须为正整数");
        }
        MedicalTechnology row = technologies.selectById(id);
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "检查检验项目不存在");
        }
        return toViews(List.of(row)).getFirst();
    }

    private List<MedicalTechnologyView> toViews(List<MedicalTechnology> rows) {
        List<Long> ids = rows.stream().filter(t -> Boolean.TRUE.equals(t.getEnabled()))
                .map(MedicalTechnology::getId).toList();
        Map<Long, EquipmentCount> counts = ids.isEmpty() ? Map.of()
                : relations.countEquipment(ids).stream()
                        .collect(Collectors.toMap(EquipmentCount::technologyId, Function.identity()));
        return rows.stream().map(t -> toView(t, counts.get(t.getId()))).toList();
    }

    // 在岗且未维修即可开单，BUSY 允许排队。
    private MedicalTechnologyView toView(MedicalTechnology t, EquipmentCount count) {
        boolean enabled = Boolean.TRUE.equals(t.getEnabled());
        UnavailableReason reason = null;
        if (!enabled) {
            reason = UnavailableReason.DISABLED;
        } else if (count == null || count.total() == 0) {
            reason = UnavailableReason.NO_EQUIPMENT;
        } else if (count.maintenance() == count.total()) {
            reason = UnavailableReason.ALL_EQUIPMENT_MAINTENANCE;
        } else if (count.available() == 0) {
            reason = count.maintenance() == 0 ? UnavailableReason.ALL_OFF_DUTY : UnavailableReason.ALL_UNAVAILABLE;
        }
        return new MedicalTechnologyView(t.getId().toString(), t.getTechName(), t.getTechType(),
                t.getTechPrice(), t.getRequiredEquipType(), t.getDepartmentId().toString(),
                enabled, reason == null, reason);
    }
}
