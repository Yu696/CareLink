package org.carelink.yu.system;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("sys_role")
public class Role extends BaseEntity {
    private String roleCode;
    private String roleName;
    private String description;
    private String status;
}
