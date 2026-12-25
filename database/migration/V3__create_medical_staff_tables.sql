-- CareLink 余组 · 科室、医生、医生科室关联、护士。主键由应用生成，时间点使用 UTC。

CREATE TABLE `department` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `department_code` VARCHAR(32) NOT NULL COMMENT '科室编码',
    `department_name` VARCHAR(100) NOT NULL COMMENT '对外名称',
    `parent_id` BIGINT NULL COMMENT '上级科室，根节点留空，禁止循环引用',
    `description` TEXT NULL COMMENT '科室介绍',
    `service_scope` TEXT NULL COMMENT '诊疗范围，导诊匹配所需',
    `keywords` JSON NOT NULL DEFAULT (JSON_ARRAY()) COMMENT '关键词数组，默认 []',
    `location` VARCHAR(200) NULL COMMENT '院内位置',
    `phone` VARCHAR(20) NULL COMMENT '科室联系电话',
    `sort_order` INT NOT NULL DEFAULT 0 COMMENT '默认 0，升序',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED（默认）、DISABLED',
    `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_department_code (`department_code`),
    KEY ix_parent_id_status_sort_order (`parent_id`, `status`, `sort_order`),
    CONSTRAINT ck_department_01 CHECK (`status` IN ('ENABLED', 'DISABLED')),
    CONSTRAINT ck_department_02 CHECK (`deleted` IN (0,1)),
    CONSTRAINT ck_department_03 CHECK (JSON_TYPE(keywords) = 'ARRAY')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='科室';

CREATE TABLE `doctor` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `user_id` BIGINT NOT NULL COMMENT '关联账号。建档须具备 DOCTOR、EXAM_DOCTOR、PHARMACIST 中至少一个有效角色',
    `employee_no` VARCHAR(32) NOT NULL COMMENT '院内工号，用于排班表导入',
    `gender` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL COMMENT 'MALE、FEMALE、UNKNOWN',
    `title` VARCHAR(50) NULL COMMENT '职称',
    `specialty` TEXT NULL COMMENT '擅长方向',
    `specialty_tags` JSON NOT NULL DEFAULT (JSON_ARRAY()) COMMENT '专长标签数组，默认 []',
    `introduction` TEXT NULL COMMENT '个人简介',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE（默认）、INACTIVE、LEFT',
    `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_user_id (`user_id`),
    UNIQUE KEY uq_employee_no (`employee_no`),
    CONSTRAINT ck_doctor_01 CHECK (`gender` IN ('MALE', 'FEMALE', 'UNKNOWN')),
    CONSTRAINT ck_doctor_02 CHECK (`status` IN ('ACTIVE', 'INACTIVE', 'LEFT')),
    CONSTRAINT ck_doctor_03 CHECK (`deleted` IN (0,1)),
    CONSTRAINT ck_doctor_04 CHECK (JSON_TYPE(specialty_tags) = 'ARRAY')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='医生';

CREATE TABLE `doctor_department` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `doctor_id` BIGINT NOT NULL COMMENT 'PUB-E07.id',
    `department_id` BIGINT NOT NULL COMMENT 'PUB-E06.id',
    `is_primary` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '主执业科室标记',
    `outpatient_enabled` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '默认 0。该医生在本科室的门诊接诊开关，只有具备 DOCTOR 角色才可开启',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED（默认）、DISABLED',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_doctor_id_department_id (`doctor_id`, `department_id`),
    KEY ix_department_id_status (`department_id`, `status`),
    UNIQUE KEY uq_enabled_primary_dept ((CASE WHEN status = 'ENABLED' AND is_primary = 1 THEN doctor_id END)),
    CONSTRAINT ck_doctor_department_01 CHECK (`is_primary` IN (0,1)),
    CONSTRAINT ck_doctor_department_02 CHECK (`outpatient_enabled` IN (0,1)),
    CONSTRAINT ck_doctor_department_03 CHECK (`status` IN ('ENABLED', 'DISABLED')),
    CONSTRAINT ck_doctor_department_04 CHECK (outpatient_enabled = 0 OR status = 'ENABLED')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='医生科室关联';

CREATE TABLE `nurse` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `user_id` BIGINT NOT NULL COMMENT '关联启用账号，须含 NURSE，护士长再授 HEAD_NURSE',
    `employee_no` VARCHAR(32) NOT NULL COMMENT '院内护士工号',
    `department_id` BIGINT NOT NULL COMMENT '所属科室，不等同于病区',
    `nurse_type` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL COMMENT 'OUTPATIENT、INPATIENT、BOTH',
    `gender` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL COMMENT 'MALE、FEMALE、UNKNOWN',
    `title` VARCHAR(50) NULL COMMENT '职称',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE、INACTIVE、LEFT',
    `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '默认 false',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_user_id (`user_id`),
    UNIQUE KEY uq_employee_no (`employee_no`),
    KEY ix_department_id_nurse_type_status (`department_id`, `nurse_type`, `status`),
    CONSTRAINT ck_nurse_01 CHECK (`nurse_type` IN ('OUTPATIENT', 'INPATIENT', 'BOTH')),
    CONSTRAINT ck_nurse_02 CHECK (`gender` IN ('MALE', 'FEMALE', 'UNKNOWN')),
    CONSTRAINT ck_nurse_03 CHECK (`status` IN ('ACTIVE', 'INACTIVE', 'LEFT')),
    CONSTRAINT ck_nurse_04 CHECK (`deleted` IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='护士';
