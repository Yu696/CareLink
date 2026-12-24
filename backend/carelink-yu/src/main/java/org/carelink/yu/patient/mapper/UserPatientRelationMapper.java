package org.carelink.yu.patient.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.carelink.yu.patient.entity.UserPatientRelation;

@Mapper
public interface UserPatientRelationMapper extends BaseMapper<UserPatientRelation> {
    @Select("SELECT * FROM user_patient_relation WHERE user_id = #{userId} AND patient_id = #{patientId}")
    UserPatientRelation findPair(@Param("userId") long userId, @Param("patientId") long patientId);

    @Select("SELECT * FROM user_patient_relation WHERE id = #{id} FOR UPDATE")
    UserPatientRelation lockById(long id);

    /** 同账号切换默认就诊人前锁定账号行，避免并发下出现两个默认项。 */
    @Select("SELECT id FROM sys_user WHERE id = #{userId} FOR UPDATE")
    Long lockUser(long userId);

    @Select("""
        SELECT COUNT(*) FROM user_patient_relation
        WHERE user_id = #{userId} AND patient_id = #{patientId}
          AND relation_type = #{relationType} AND status = 'ACTIVE'
        """)
    int countActiveRelation(@Param("userId") long userId, @Param("patientId") long patientId,
                            @Param("relationType") String relationType);

    @Select("""
        SELECT * FROM user_patient_relation
        WHERE user_id = #{userId} AND patient_id = #{patientId} AND status = 'ACTIVE' LIMIT 1
        """)
    UserPatientRelation findActivePair(@Param("userId") long userId, @Param("patientId") long patientId);

    @Select("""
        SELECT relation_type FROM user_patient_relation
        WHERE user_id = #{userId} AND patient_id = #{patientId} AND status = 'ACTIVE' LIMIT 1
        """)
    String findActiveRelationType(@Param("userId") long userId, @Param("patientId") long patientId);

    @Select("""
        SELECT COUNT(*) FROM user_patient_relation
        WHERE user_id = #{userId} AND patient_id = #{patientId}
          AND relation_type = 'SELF' AND status = 'ACTIVE' AND verified_at IS NOT NULL
        """)
    int countVerifiedActiveSelf(@Param("userId") long userId, @Param("patientId") long patientId);

    @Select("""
        SELECT patient_id FROM user_patient_relation
        WHERE user_id = #{userId} AND status = 'ACTIVE'
        """)
    java.util.List<Long> activePatientIds(long userId);

    @Select("""
        SELECT patient_id FROM user_patient_relation
        WHERE user_id = #{userId} AND status = 'ACTIVE'
          AND relation_type = 'SELF' AND verified_at IS NOT NULL
        """)
    java.util.List<Long> activeSelfPatientIds(long userId);
}
