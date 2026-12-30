-- CareLink 余组 · 站内通知。主键由应用生成，时间点使用 UTC。

CREATE TABLE `notification` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `user_id` BIGINT NOT NULL COMMENT '接收账号，非 patientId',
    `title` VARCHAR(100) NOT NULL COMMENT '消息标题',
    `content` TEXT NOT NULL COMMENT '展示内容，避免包含敏感原文',
    `message_type` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '来自通知模板，见 COM-10',
    `biz_type` VARCHAR(32) NOT NULL COMMENT 'REGISTRATION、WAITLIST、PAYMENT、RECORD、INPATIENT、PRESCRIPTION、SYSTEM',
    `biz_id` BIGINT NULL COMMENT '业务主键，纯系统通知可空',
    `is_read` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '默认 false',
    `read_time` DATETIME(3) NULL COMMENT '首次已读时间，重复操作不覆盖',
    PRIMARY KEY (`id`),
    KEY ix_user_id_is_read_create_time (`user_id`, `is_read`, `create_time`),
    KEY ix_biz_type_biz_id (`biz_type`, `biz_id`),
    CONSTRAINT ck_notification_01 CHECK (`is_read` IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='站内通知';
