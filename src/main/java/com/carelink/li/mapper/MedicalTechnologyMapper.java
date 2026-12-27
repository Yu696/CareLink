package com.carelink.li.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.carelink.li.entity.MedicalTechnology;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface MedicalTechnologyMapper extends BaseMapper<MedicalTechnology> {

    long countCatalog(@Param("type") String type, @Param("keyword") String keyword,
                      @Param("enabled") boolean enabled);

    List<MedicalTechnology> findPage(@Param("type") String type, @Param("keyword") String keyword,
                                     @Param("enabled") boolean enabled, @Param("offset") long offset,
                                     @Param("size") int size);
}
