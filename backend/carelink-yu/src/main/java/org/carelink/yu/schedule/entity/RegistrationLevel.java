package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.enums.EnableStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** PUB-E09 号别 · registration_level */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("registration_level")
public class RegistrationLevel extends BaseEntity {

    @TableField("level_code")
    private String levelCode;

    @TableField("registration_level_name")
    private String registrationLevelName;

    @TableField("registration_fee")
    private BigDecimal registrationFee;

    @TableField("description")
    private String description;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField("status")
    private EnableStatus status;

    @TableField("deleted")
    private Boolean deleted;
}
