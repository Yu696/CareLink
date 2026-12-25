-- CareLink 余组 · 文件资源。主键由应用生成，时间点使用 UTC。

CREATE TABLE `sys_file` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `original_name` VARCHAR(255) NOT NULL COMMENT '原文件展示名',
    `storage_name` VARCHAR(128) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '服务端生成的唯一存储键',
    `storage_path` VARCHAR(500) NOT NULL COMMENT '挂载卷内相对路径，仅后端读取',
    `file_size` BIGINT NOT NULL COMMENT '实际字节数',
    `content_type` VARCHAR(100) NOT NULL COMMENT '后端校验后的文件类型',
    `biz_type` VARCHAR(32) NOT NULL COMMENT 'AVATAR、SCHEDULE_IMPORT、RECORD_ATTACHMENT、REPORT、EMR_ARCHIVE、EMR_ATTACHMENT、RAG_DOCUMENT',
    `biz_id` BIGINT NULL COMMENT '绑定的业务主键，先上传后绑定时暂空',
    `uploader_id` BIGINT NOT NULL COMMENT '操作人账号，从可信上下文获取',
    `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除，默认 false',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_storage_name (`storage_name`),
    KEY ix_biz_type_biz_id (`biz_type`, `biz_id`),
    KEY ix_uploader_id_create_time (`uploader_id`, `create_time`),
    CONSTRAINT ck_sys_file_01 CHECK (`deleted` IN (0,1)),
    CONSTRAINT ck_sys_file_02 CHECK (file_size >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文件资源';
