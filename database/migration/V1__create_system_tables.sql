-- CareLink 余组 · 系统账号、角色、用户角色。主键由应用生成，时间点使用 UTC。

CREATE TABLE `sys_user` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `username` VARCHAR(64) NOT NULL COMMENT '登录名，去首尾空格后按统一大小写规则查重',
    `password` VARCHAR(255) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '仅保存密码哈希，不返回、不记入业务日志',
    `real_name` VARCHAR(100) NULL COMMENT '职工建档必填，医生展示姓名取此值',
    `phone` VARCHAR(20) NULL COMMENT '账号联系电话',
    `avatar` BIGINT NULL COMMENT '头像文件 ID，指向 PUB-E11，响应映射为可访问的相对路径',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED（默认）、DISABLED',
    `last_login_time` DATETIME(3) NULL COMMENT '最近一次成功登录时间',
    `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_username (`username`),
    CONSTRAINT ck_sys_user_01 CHECK (`status` IN ('ENABLED', 'DISABLED')),
    CONSTRAINT ck_sys_user_02 CHECK (`deleted` IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='系统账号';

CREATE TABLE `sys_role` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `role_name` VARCHAR(50) NOT NULL COMMENT '展示名',
    `role_code` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL COMMENT 'ADMIN、PATIENT、DOCTOR、EXAM_DOCTOR、NURSE、PHARMACIST、RESIDENT、ATTENDING、CHIEF、HEAD_NURSE、QC_OFFICER',
    `description` VARCHAR(255) NULL COMMENT '角色说明',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED（默认）、DISABLED',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_role_code (`role_code`),
    CONSTRAINT ck_sys_role_01 CHECK (`status` IN ('ENABLED', 'DISABLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色';

CREATE TABLE `sys_user_role` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `user_id` BIGINT NOT NULL COMMENT 'PUB-E01.id',
    `role_id` BIGINT NOT NULL COMMENT 'PUB-E02.id',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_user_id_role_id (`user_id`, `role_id`),
    KEY ix_role_id (`role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户角色';
