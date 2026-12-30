package org.carelink.yu.system;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("sys_user")
public class UserAccount extends BaseEntity {
    private String username;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String password;
    private String realName;
    private String phone;
    private Long avatar;
    private String status;
    private LocalDateTime lastLoginTime;
    @TableLogic
    private Integer deleted;
}
