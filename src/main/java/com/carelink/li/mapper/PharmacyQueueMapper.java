package com.carelink.li.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.carelink.li.entity.PharmacyQueue;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface PharmacyQueueMapper extends BaseMapper<PharmacyQueue> {

    /** 当前全局最大排队序号；空表返回 0。 */
    @Select("SELECT COALESCE(MAX(queue_number), 0) FROM pharmacy_queue")
    Integer selectMaxQueueNumber();
}
