package org.carelink.yu.medicalstaff;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

/** PUB-E12 护士档案。姓名、头像来自 sys_user，科室名称来自 department。 */
@Getter
@Setter
@TableName("nurse")
public class Nurse extends BaseEntity {
    private Long userId;
    private String employeeNo;
    private Long departmentId;
    private String nurseType;
    private String gender;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String title;
    private String status;
    @TableLogic
    private Integer deleted;
}
