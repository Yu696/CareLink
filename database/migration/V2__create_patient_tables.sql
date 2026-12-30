-- CareLink 余组 · 患者档案、就诊人授权。主键由应用生成，时间点使用 UTC。

CREATE TABLE `patient` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `patient_no` VARCHAR(32) NOT NULL COMMENT '院内患者编号，服务端分配',
    `patient_name` VARCHAR(50) NOT NULL COMMENT '姓名，预约、候补写快照时必填',
    `gender` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL COMMENT 'MALE、FEMALE、UNKNOWN',
    `birth_date` DATE NULL COMMENT '出生日期，不晚于当日，未知留空',
    `id_card` VARCHAR(512) NULL COMMENT '按需采集，保护后存储，普通查询不返回原值',
    `phone` VARCHAR(20) NULL COMMENT '患者联系号码，独立于账号手机号',
    `address` VARCHAR(255) NULL COMMENT '联系地址',
    `emergency_contact` VARCHAR(50) NULL COMMENT '紧急联系人',
    `emergency_phone` VARCHAR(20) NULL COMMENT '紧急联系电话',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED（默认）、DISABLED',
    `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除，解绑不修改此字段',
    `insurance_type` VARCHAR(24) COLLATE utf8mb4_0900_bin NULL COMMENT '新增。EMPLOYEE_MI、RESIDENT_MI、SELF_PAY、COMMERCIAL、CROSS_PROVINCE。未知为空',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_patient_no (`patient_no`),
    KEY ix_patient_name (`patient_name`),
    CONSTRAINT ck_patient_01 CHECK (`gender` IN ('MALE', 'FEMALE', 'UNKNOWN')),
    CONSTRAINT ck_patient_02 CHECK (`status` IN ('ENABLED', 'DISABLED')),
    CONSTRAINT ck_patient_03 CHECK (`deleted` IN (0,1)),
    CONSTRAINT ck_patient_04 CHECK (`insurance_type` IN ('EMPLOYEE_MI', 'RESIDENT_MI', 'SELF_PAY', 'COMMERCIAL', 'CROSS_PROVINCE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='患者档案';

CREATE TABLE `user_patient_relation` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `user_id` BIGINT NOT NULL COMMENT '操作账号 PUB-E01.id',
    `patient_id` BIGINT NOT NULL COMMENT '被授权就诊人 PUB-E04.id',
    `relation_type` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL COMMENT 'SELF、PARENT、CHILD、SPOUSE、OTHER，描述就诊人相对账号持有人的关系',
    `is_default` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '默认 false，仅 ACTIVE 可设默认',
    `status` VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING（待确认）、ACTIVE（有效）、REVOKED（已解除或拒绝）',
    `verified_at` DATETIME(3) NULL COMMENT '最近一次确认授权的时间，待确认时为空',
    `verified_by` BIGINT NULL COMMENT '确认授权的账号 ID，用于区分本人确认和管理员核验',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_user_id_patient_id (`user_id`, `patient_id`),
    KEY ix_patient_id_status (`patient_id`, `status`),
    KEY ix_user_id_status_is_default (`user_id`, `status`, `is_default`),
    UNIQUE KEY uq_active_default_patient ((CASE WHEN status = 'ACTIVE' AND is_default = 1 THEN user_id END)),
    UNIQUE KEY uq_active_self ((CASE WHEN status = 'ACTIVE' AND relation_type = 'SELF' THEN patient_id END)),
    CONSTRAINT ck_user_patient_relation_01 CHECK (`relation_type` IN ('SELF', 'PARENT', 'CHILD', 'SPOUSE', 'OTHER')),
    CONSTRAINT ck_user_patient_relation_02 CHECK (`is_default` IN (0,1)),
    CONSTRAINT ck_user_patient_relation_03 CHECK (`status` IN ('PENDING', 'ACTIVE', 'REVOKED')),
    CONSTRAINT ck_user_patient_relation_04 CHECK (is_default = 0 OR status = 'ACTIVE')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='就诊人授权';
