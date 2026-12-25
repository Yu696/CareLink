package org.carelink.yu.patient.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("user_patient_relation")
public class UserPatientRelation extends BaseEntity {
    private Long userId;
    private Long patientId;
    private String relationType;
    @TableField("is_default")
    private Boolean isDefault;
    private String status;
    private LocalDateTime verifiedAt;
    private Long verifiedBy;
}
