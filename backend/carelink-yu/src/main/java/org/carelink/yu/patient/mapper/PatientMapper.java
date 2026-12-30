package org.carelink.yu.patient.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.carelink.yu.patient.entity.Patient;

@Mapper
public interface PatientMapper extends BaseMapper<Patient> {
    @Select("SELECT id FROM patient WHERE patient_no = #{patientNo} AND deleted = 0")
    Long findIdByNo(String patientNo);

    @Select("SELECT id FROM patient WHERE id = #{id} FOR UPDATE")
    Long lockById(long id);
}
