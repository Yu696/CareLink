package org.carelink.yu.notification.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import org.carelink.common.BaseEntity;

@Getter
@Setter
@TableName("notification")
public class Notification extends BaseEntity {
    private Long userId;
    private String title;
    private String content;
    private String messageType;
    private String bizType;
    private Long bizId;
    @TableField("is_read")
    private Boolean isRead;
    private LocalDateTime readTime;
}
