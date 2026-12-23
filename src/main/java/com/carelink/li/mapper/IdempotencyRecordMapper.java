package com.carelink.li.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.carelink.li.entity.IdempotencyRecord;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IdempotencyRecordMapper extends BaseMapper<IdempotencyRecord> {
}
