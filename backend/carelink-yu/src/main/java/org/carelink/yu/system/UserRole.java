package org.carelink.yu.system;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("sys_user_role")
public class UserRole extends BaseEntity {
    private Long userId;
    private Long roleId;
}
