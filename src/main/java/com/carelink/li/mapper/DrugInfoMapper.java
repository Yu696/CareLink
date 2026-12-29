package com.carelink.li.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.carelink.li.entity.DrugInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DrugInfoMapper extends BaseMapper<DrugInfo> {

    /**
     * 补货时锁定药品行，基于最新已提交库存计算补货后数量，避免并发补货互相覆盖。
     */
    @Select("SELECT * FROM drug_info WHERE id = #{id} FOR UPDATE")
    DrugInfo lockById(@Param("id") long id);
}
