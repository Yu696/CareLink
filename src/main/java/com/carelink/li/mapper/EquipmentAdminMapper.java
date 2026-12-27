package com.carelink.li.mapper;

import com.carelink.li.dto.EquipmentAdmin.*;
import com.carelink.li.entity.MedicalEquipment;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface EquipmentAdminMapper {
    // 每个管理员使用一条互斥记录，避免并发重放重复建档，不依赖初始项目或设备。
    @Insert("""
            INSERT INTO idempotency_record(id,caller,action,idempotency_key,request_hash)
            VALUES(#{id},'EQUIPMENT-ADMIN','WRITE-LOCK',#{actor},'lock')
            ON DUPLICATE KEY UPDATE id=id
            """)
    void lockActor(@Param("id") long id,@Param("actor") String actor);

    String QUERY = """
            SELECT CAST(m.id AS CHAR) equipment_id,m.equip_code,m.equip_name,m.equip_type,m.equip_state,
                   m.on_duty,CAST(m.duty_doctor_id AS CHAR) duty_doctor_id,CAST(m.department_id AS CHAR) department_id,
                   m.service_zone,m.location,m.enabled,
                   IF(m.enabled=1 AND m.on_duty=1 AND d.on_duty=1 AND m.equip_state IN ('IDLE','BUSY'),1,0) assignable,
                   (SELECT COUNT(*) FROM exam_queue q WHERE q.equipment_id=m.id
                     AND q.queue_state IN ('WAITING','CALLING','SERVING') AND
            """ + ExamLineMapper.ACTIVE + """
                   ) waiting_count
            FROM medical_equipment m LEFT JOIN exam_doctor d
            ON d.doctor_id=m.duty_doctor_id AND d.department_id=m.department_id
            """;

    @Select("<script> SELECT * FROM (" + QUERY + """
            WHERE 1=1
            <if test="f.departmentId != null"> AND m.department_id=#{f.departmentId}</if>
            <if test="f.equipType != null"> AND m.equip_type=#{f.equipType}</if>
            <if test="f.onDuty != null"> AND m.on_duty=#{f.onDuty}</if>
            <if test="f.enabled != null"> AND m.enabled=#{f.enabled}</if>
            <if test="f.keyword != null"> AND (LOCATE(#{f.keyword},m.equip_code)>0 OR LOCATE(#{f.keyword},m.equip_name)>0)</if>
            <if test="f.medicalTechnologyId != null">
              AND EXISTS (SELECT 1 FROM tech_equipment_rel r JOIN medical_technology t ON t.id=r.medical_technology_id
                WHERE r.equipment_id=m.id AND t.id=#{f.medicalTechnologyId} AND t.department_id=m.department_id
                  AND t.required_equip_type=m.equip_type AND r.enabled=1 AND t.enabled=1)
            </if>
            ) s <if test="f.assignableOnly == true"> WHERE s.assignable=1 </if>
            ORDER BY s.equip_code,s.equipment_id
            </script>
            """)
    List<State> list(@Param("f") Filter filter);

    @Select(QUERY + " WHERE m.id=#{id}")
    State state(long id);

    @Select("SELECT * FROM medical_equipment WHERE id=#{id} FOR UPDATE")
    MedicalEquipment lock(long id);

    @Select("SELECT CAST(medical_technology_id AS CHAR) FROM tech_equipment_rel WHERE equipment_id=#{id} AND enabled=1 ORDER BY medical_technology_id")
    List<String> projects(long id);

    @Select("SELECT department_id FROM exam_doctor WHERE doctor_id=#{id} FOR SHARE")
    Long doctorDepartment(long id);

    @Select("""
            SELECT t.id FROM medical_technology t JOIN medical_equipment m ON t.department_id=m.department_id
            AND t.required_equip_type=m.equip_type WHERE m.id=#{equipment} AND t.id=#{tech} AND t.enabled=1 FOR SHARE
            """)
    Long compatible(@Param("equipment") long equipment, @Param("tech") long tech);

    @Insert("""
            INSERT INTO medical_equipment(id,equip_code,equip_name,equip_type,department_id,service_zone,location,enabled,on_duty)
            VALUES(#{id},#{f.equipCode},#{f.equipName},#{f.equipType},#{f.departmentId},#{f.serviceZone},#{f.location},0,0)
            """)
    int create(@Param("id") long id, @Param("f") Form form);

    @Update("""
            UPDATE medical_equipment SET equip_code=#{f.equipCode},equip_name=#{f.equipName},equip_type=#{f.equipType},
              service_zone=#{f.serviceZone},location=#{f.location} WHERE id=#{id}
            """)
    int edit(@Param("id") long id, @Param("f") Form form);

    @Update("UPDATE medical_equipment SET enabled=#{enabled},on_duty=IF(#{enabled},on_duty,0) WHERE id=#{id}")
    int enable(@Param("id") long id,@Param("enabled") boolean enabled);

    @Update("UPDATE medical_equipment SET duty_doctor_id=#{doctor,jdbcType=BIGINT},on_duty=0 WHERE id=#{id}")
    int bind(@Param("id") long id,@Param("doctor") Long doctor);

    @Insert("""
            INSERT INTO tech_equipment_rel(id,equipment_id,medical_technology_id,enabled) VALUES(#{id},#{equipment},#{tech},1)
            ON DUPLICATE KEY UPDATE enabled=1
            """)
    int link(@Param("id") long id,@Param("equipment") long equipment,@Param("tech") long tech);

    @Update("UPDATE tech_equipment_rel SET enabled=0 WHERE equipment_id=#{equipment} AND medical_technology_id=#{tech}")
    int unlink(@Param("equipment") long equipment,@Param("tech") long tech);
}
