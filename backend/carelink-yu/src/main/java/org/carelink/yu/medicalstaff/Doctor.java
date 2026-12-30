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

/** PUB-E07 医生档案。姓名、头像来自 sys_user，不在本表重复保存。 */
@Getter
@Setter
@TableName(value = "doctor", autoResultMap = true)
public class Doctor extends BaseEntity {
    private Long userId;
    private String employeeNo;
    private String gender;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String title;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String specialty;
    @TableField(typeHandler = JacksonTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private List<String> specialtyTags;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String introduction;
    private String status;
    @TableLogic
    private Integer deleted;
}
