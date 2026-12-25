-- CareLink 余组 · 号别。主键由应用生成，时间点使用 UTC。

CREATE TABLE `registration_level` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `level_code` VARCHAR(32) NOT NULL COMMENT '稳定编码，例如 NORMAL、EXPERT、SPECIAL',
    `registration_level_name` VARCHAR(50) NOT NULL COMMENT '号别名称',
    `registration_fee` DECIMAL(10,2) NOT NULL COMMENT '一期有偿挂号，必须大于 0',
    `description` VARCHAR(255) NULL COMMENT '适用说明',
    `sort_order` INT NOT NULL DEFAULT 0 COMMENT '默认 0',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED（默认）、DISABLED',
    `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_level_code (`level_code`),
    KEY ix_status_sort_order (`status`, `sort_order`),
    CONSTRAINT ck_registration_level_01 CHECK (`status` IN ('ENABLED', 'DISABLED')),
    CONSTRAINT ck_registration_level_02 CHECK (`deleted` IN (0,1)),
    CONSTRAINT ck_registration_level_03 CHECK (registration_fee > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='号别';
