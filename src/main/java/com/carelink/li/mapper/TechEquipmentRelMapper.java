package com.carelink.li.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.carelink.li.entity.TechEquipmentRel;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TechEquipmentRelMapper extends BaseMapper<TechEquipmentRel> {

    record EquipmentCount(Long technologyId, long total, long maintenance, long available) {}

    // 保留维修设备参与计数，否则无法区分“无有效关联”和“全部维修”。
    @Select("""
            <script>
            SELECT r.medical_technology_id AS technologyId, COUNT(*) AS total,
                   COUNT(CASE WHEN e.equip_state = 'MAINTENANCE' THEN 1 END) AS maintenance,
                   COUNT(CASE WHEN e.equip_state IN ('IDLE','BUSY') AND e.on_duty=1
                              AND d.on_duty=1 THEN 1 END) AS available
            FROM tech_equipment_rel r
            JOIN medical_equipment e ON e.id = r.equipment_id AND e.enabled = 1
            JOIN medical_technology t ON t.id=r.medical_technology_id
              AND t.department_id=e.department_id AND t.required_equip_type=e.equip_type
            LEFT JOIN exam_doctor d ON d.doctor_id=e.duty_doctor_id AND d.department_id=e.department_id
            WHERE r.enabled = 1 AND r.medical_technology_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            GROUP BY r.medical_technology_id
            </script>
            """)
    List<EquipmentCount> countEquipment(@Param("ids") List<Long> ids);
}
