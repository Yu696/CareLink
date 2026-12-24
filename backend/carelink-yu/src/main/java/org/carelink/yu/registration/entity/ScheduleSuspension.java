package org.carelink.yu.registration.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("schedule_suspension")
public class ScheduleSuspension extends BaseEntity {
    private Long scheduleId;
    private String reason;
    private Integer affectedOrderCount;
    private Long operatorId;
}
