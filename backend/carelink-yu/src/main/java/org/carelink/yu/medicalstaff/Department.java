package org.carelink.yu.medicalstaff;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

/** PUB-E06 科室。表结构见 database/migration/V3__create_medical_staff_tables.sql。 */
@Getter
@Setter
@TableName(value = "department", autoResultMap = true)
public class Department extends BaseEntity {
    private String departmentCode;
    private String departmentName;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long parentId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String serviceScope;
    @TableField(typeHandler = JacksonTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private List<String> keywords;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String location;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String phone;
    private Integer sortOrder;
    private String status;
    @TableLogic
    private Integer deleted;
}
