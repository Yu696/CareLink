package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.enums.EnableStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** SCH-E01 诊室 · clinic_room */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("clinic_room")
public class ClinicRoom extends BaseEntity {

    @TableField("department_id")
    private Long departmentId;

    @TableField("code")
    private String code;

    @TableField("name")
    private String name;

    @TableField("location")
    private String location;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField("status")
    private EnableStatus status;

    @TableField("remark")
    private String remark;
}
