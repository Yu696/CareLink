package org.carelink.yu.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.carelink.yu.schedule.entity.WeekPlan;

@Mapper
public interface WeekPlanMapper extends BaseMapper<WeekPlan> {

    @Select("SELECT COALESCE(MAX(revision), 0) FROM week_plan WHERE department_id = #{departmentId} AND week_code = #{weekCode}")
    int selectMaxRevision(@Param("departmentId") Long departmentId, @Param("weekCode") String weekCode);
}
