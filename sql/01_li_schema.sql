-- CareLink 李组 · 医技与药房
-- 数据库脚本 v1.1
-- 依据：CareLink-develop 三组联合设计 + 第二组精细化要求 + 公共技术栈 ASSIGN_ID
-- 约定：BIGINT 主键由服务端按 MyBatis-Plus ASSIGN_ID 生成，数据库不使用自增
-- 跨组只保存对方 ID，不建跨库外键；时间 DATETIME(3) UTC
-- 本脚本含 DROP TABLE IF EXISTS，仅允许在空的开发库执行。已有数据的库请改用 sql/04_li_schema_deploy.sql

CREATE DATABASE IF NOT EXISTS carelink_li
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE carelink_li;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS site_account_session;
DROP TABLE IF EXISTS site_account;
DROP TABLE IF EXISTS idempotency_record;
DROP TABLE IF EXISTS ai_invoke_log;
DROP TABLE IF EXISTS drug_interaction;
DROP TABLE IF EXISTS pharmacy_dispense_item;
DROP TABLE IF EXISTS pharmacy_dispense;
DROP TABLE IF EXISTS pharmacy_review;
DROP TABLE IF EXISTS pharmacy_queue;
DROP TABLE IF EXISTS ai_diagnosis_advice;
DROP TABLE IF EXISTS exam_queue;
DROP TABLE IF EXISTS exam_execution;
DROP TABLE IF EXISTS tech_equipment_rel;
DROP TABLE IF EXISTS medical_equipment;
DROP TABLE IF EXISTS medical_technology;
DROP TABLE IF EXISTS drug_info;
DROP TABLE IF EXISTS pharmacist;
DROP TABLE IF EXISTS exam_doctor;

SET FOREIGN_KEY_CHECKS = 1;

-- L1 检查医生扩展
CREATE TABLE exam_doctor (
  id              BIGINT       NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  doctor_id       BIGINT       NOT NULL COMMENT '余组 doctor.id',
  department_id   BIGINT       NOT NULL COMMENT '当前工作科室，引用余组 department.id',
  on_duty         TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否在岗：0否 1是',
  service_zone    VARCHAR(32)  NULL COMMENT '放射区 / 检验区 / 超声区',
  created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间 UTC',
  updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间 UTC',
  PRIMARY KEY (id),
  UNIQUE KEY uk_exam_doctor_doctor_id (doctor_id),
  KEY idx_exam_doctor_dept_duty (department_id, on_duty)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检查检验科医生业务扩展';

-- L2 药师扩展
CREATE TABLE pharmacist (
  id              BIGINT       NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成，不对外作为 pharmacistId',
  doctor_id       BIGINT       NOT NULL COMMENT '余组 doctor.id，跨组 pharmacistId 取该值',
  department_id   BIGINT       NOT NULL COMMENT '药房科室',
  on_duty         TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否在岗：0否 1是',
  created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_pharmacist_doctor_id (doctor_id),
  KEY idx_pharmacist_dept_duty (department_id, on_duty)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='药师业务扩展';

-- L3 检查检验项目字典
CREATE TABLE medical_technology (
  id                   BIGINT         NOT NULL COMMENT 'medicalTechnologyId，服务端 ASSIGN_ID 生成',
  tech_code            VARCHAR(64)    NOT NULL COMMENT '项目编码',
  tech_name            VARCHAR(128)   NOT NULL COMMENT '项目名称',
  tech_type            VARCHAR(16)    NOT NULL COMMENT 'CHECK / INSPECTION',
  tech_price           DECIMAL(12,2)  NOT NULL COMMENT '单价',
  tech_format          VARCHAR(64)    NULL COMMENT '规格',
  price_type           VARCHAR(64)    NULL COMMENT '费用分类：EXAM_FEE / LAB_FEE',
  required_equip_type  VARCHAR(32)    NULL COMMENT '所需仪器类型，如 CT / 血常规窗口',
  department_id        BIGINT         NOT NULL COMMENT '执行科室',
  enabled              TINYINT(1)     NOT NULL DEFAULT 1 COMMENT '是否启用',
  created_at           DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at           DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_medical_technology_code (tech_code),
  KEY idx_medical_technology_type_enabled (tech_type, enabled),
  KEY idx_medical_technology_dept (department_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检查检验项目字典';

-- L4 检查检验仪器。在岗字段沿用联合设计 on_duty
CREATE TABLE medical_equipment (
  id              BIGINT        NOT NULL COMMENT 'equipmentId，服务端 ASSIGN_ID 生成',
  equip_code      VARCHAR(64)   NOT NULL COMMENT '仪器编码',
  equip_name      VARCHAR(128)  NOT NULL COMMENT '仪器名称',
  equip_type      VARCHAR(32)   NOT NULL COMMENT '仪器类型，与 required_equip_type 匹配',
  equip_state     VARCHAR(16)   NOT NULL DEFAULT 'IDLE' COMMENT '运行状态：IDLE / BUSY / MAINTENANCE',
  on_duty         TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '是否在岗：0否 1是',
  duty_doctor_id  BIGINT        NULL COMMENT '当前值守检查医生 doctorId',
  department_id   BIGINT        NOT NULL COMMENT '所属科室',
  service_zone    VARCHAR(64)   NULL COMMENT '放射区 / 检验区 / 超声区',
  location        VARCHAR(128)  NULL COMMENT '位置',
  enabled         TINYINT(1)    NOT NULL DEFAULT 1 COMMENT '是否启用，停用后不参与分诊',
  created_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_medical_equipment_code (equip_code),
  KEY idx_medical_equipment_type_duty (equip_type, on_duty, enabled),
  KEY idx_medical_equipment_dept (department_id),
  KEY idx_medical_equipment_duty_doctor (duty_doctor_id),
  CONSTRAINT chk_medical_equipment_equip_state CHECK (equip_state IN ('IDLE', 'BUSY', 'MAINTENANCE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检查检验仪器';

-- L5 项目与仪器匹配
CREATE TABLE tech_equipment_rel (
  id                      BIGINT      NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  medical_technology_id   BIGINT      NOT NULL COMMENT '检查项目',
  equipment_id            BIGINT      NOT NULL COMMENT '可执行仪器',
  enabled                 TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否启用',
  created_at              DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at              DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_tech_equipment (medical_technology_id, equipment_id),
  KEY idx_tech_equipment_equipment (equipment_id),
  CONSTRAINT fk_tech_equipment_tech FOREIGN KEY (medical_technology_id) REFERENCES medical_technology (id),
  CONSTRAINT fk_tech_equipment_equip FOREIGN KEY (equipment_id) REFERENCES medical_equipment (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='项目与仪器适症匹配';

-- L12 药品与库存。联合设计约定不预扣
CREATE TABLE drug_info (
  id                BIGINT         NOT NULL COMMENT 'drugId，服务端 ASSIGN_ID 生成',
  drug_code         VARCHAR(64)    NOT NULL COMMENT '药品编码',
  drug_name         VARCHAR(128)   NOT NULL COMMENT '名称',
  drug_format       VARCHAR(64)    NULL COMMENT '规格',
  drug_unit         VARCHAR(16)    NULL COMMENT '包装单位',
  manufacturer      VARCHAR(255)   NULL COMMENT '生产厂家',
  drug_price        DECIMAL(12,2)  NOT NULL COMMENT '单价',
  stock_quantity    DECIMAL(12,3)  NOT NULL DEFAULT 0 COMMENT '当前真实库存，不预扣',
  stock_warning     DECIMAL(12,3)  NULL COMMENT '预警阈值',
  substitute_group  VARCHAR(32)    NULL COMMENT '可替代分组',
  usage_notice      VARCHAR(512)   NULL COMMENT '服用注意事项',
  enabled           TINYINT(1)     NOT NULL DEFAULT 1 COMMENT '是否启用',
  created_at        DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at        DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_drug_info_code (drug_code),
  KEY idx_drug_info_name (drug_name),
  KEY idx_drug_info_substitute (substitute_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='药品与库存';

-- 药品相互作用，支撑 LI-DRUG-04
CREATE TABLE drug_interaction (
  id            BIGINT        NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  drug_id_a     BIGINT        NOT NULL COMMENT '药品 A，约定 drug_id_a < drug_id_b',
  drug_id_b     BIGINT        NOT NULL COMMENT '药品 B',
  severity      VARCHAR(16)   NOT NULL COMMENT 'MILD / MODERATE / SEVERE',
  description   VARCHAR(500)  NOT NULL COMMENT '相互作用说明',
  enabled       TINYINT(1)    NOT NULL DEFAULT 1,
  created_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_drug_interaction_pair (drug_id_a, drug_id_b),
  CONSTRAINT fk_drug_interaction_a FOREIGN KEY (drug_id_a) REFERENCES drug_info (id),
  CONSTRAINT fk_drug_interaction_b FOREIGN KEY (drug_id_b) REFERENCES drug_info (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='药品相互作用知识';

-- L6 检查执行
CREATE TABLE exam_execution (
  id                     BIGINT         NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  exam_order_id          BIGINT         NOT NULL COMMENT '沈组总单',
  exam_order_no          VARCHAR(32)    NOT NULL COMMENT '沈组总单号快照',
  exam_request_id        BIGINT         NOT NULL COMMENT '沈组分项，幂等接收键',
  registration_id        BIGINT         NOT NULL COMMENT '挂号单',
  patient_id             BIGINT         NOT NULL COMMENT '患者',
  ordering_doctor_id     BIGINT         NULL COMMENT '开单门诊医生',
  medical_technology_id  BIGINT         NOT NULL COMMENT '项目',
  exam_type              VARCHAR(16)    NOT NULL COMMENT 'CHECK / INSPECTION',
  request_info           VARCHAR(500)   NOT NULL COMMENT '目的快照',
  item_name              VARCHAR(128)   NOT NULL COMMENT '项目名称快照',
  item_price             DECIMAL(12,2)  NOT NULL COMMENT '单价快照',
  quantity               DECIMAL(12,3)  NOT NULL DEFAULT 1 COMMENT '数量',
  pay_order_no           VARCHAR(32)    NOT NULL COMMENT '余组缴费单号',
  pay_status             VARCHAR(24)    NOT NULL COMMENT '接收时须为 PAID',
  exam_state             VARCHAR(16)    NOT NULL COMMENT '与沈组同步的业务状态',
  equipment_id           BIGINT         NULL COMMENT '分诊仪器',
  assign_reason          VARCHAR(500)   NULL COMMENT '分诊原因',
  exam_result            TEXT           NULL COMMENT '结果',
  result_file_id         BIGINT         NULL COMMENT '报告文件 ID，对应余组 fileId',
  finish_time            DATETIME(3)    NULL COMMENT '完成时间',
  executor_doctor_id     BIGINT         NULL COMMENT '执行医生 doctorId',
  cancelled              TINYINT(1)     NOT NULL DEFAULT 0 COMMENT '是否已撤销。即使先收到撤销也不得重新执行',
  cancel_reason          VARCHAR(500)   NULL COMMENT '撤销原因',
  cancelled_at           DATETIME(3)    NULL COMMENT '撤销时间',
  created_at             DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at             DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_exam_execution_request (exam_request_id),
  KEY idx_exam_execution_order (exam_order_id),
  KEY idx_exam_execution_registration (registration_id, exam_type),
  KEY idx_exam_execution_state (exam_state),
  KEY idx_exam_execution_equipment (equipment_id),
  CONSTRAINT fk_exam_execution_tech FOREIGN KEY (medical_technology_id) REFERENCES medical_technology (id),
  CONSTRAINT fk_exam_execution_equip FOREIGN KEY (equipment_id) REFERENCES medical_equipment (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='已缴费申请的执行、分诊、结果';

-- L7 检查候检队列
CREATE TABLE exam_queue (
  id                BIGINT       NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  exam_request_id   BIGINT       NOT NULL COMMENT '检查分项',
  registration_id   BIGINT       NOT NULL COMMENT '挂号单',
  patient_id        BIGINT       NOT NULL COMMENT '患者',
  exam_type         VARCHAR(16)  NOT NULL COMMENT 'CHECK / INSPECTION',
  equipment_id      BIGINT       NULL COMMENT '分诊前为空，分配完成后才允许叫号',
  queue_number      INT          NOT NULL COMMENT '排队序号',
  queue_state       VARCHAR(16)  NOT NULL COMMENT 'WAITING / CALLING / SERVING / DONE / CANCELLED',
  check_in_time     DATETIME(3)  NOT NULL COMMENT '沈组返回的签到时间',
  call_time         DATETIME(3)  NULL COMMENT '最近一次叫号时间',
  caller_doctor_id  BIGINT       NULL COMMENT '叫号检查医生 doctorId',
  finish_time       DATETIME(3)  NULL COMMENT '完成时间',
  created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_exam_queue_request (exam_request_id),
  KEY idx_exam_queue_equipment_state (equipment_id, queue_state, queue_number),
  KEY idx_exam_queue_registration (registration_id),
  CONSTRAINT fk_exam_queue_execution FOREIGN KEY (exam_request_id) REFERENCES exam_execution (exam_request_id),
  CONSTRAINT fk_exam_queue_equip FOREIGN KEY (equipment_id) REFERENCES medical_equipment (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检查候检队列';

-- L8 检查完成后的 AI 诊断
CREATE TABLE ai_diagnosis_advice (
  id                 BIGINT       NOT NULL COMMENT 'adviceId，服务端 ASSIGN_ID 生成',
  exam_order_id      BIGINT       NOT NULL COMMENT '检查总单',
  registration_id    BIGINT       NOT NULL COMMENT '挂号单',
  patient_id         BIGINT       NOT NULL COMMENT '患者',
  diagnosis_advice   TEXT         NOT NULL COMMENT 'AI 诊断建议',
  evidence           TEXT         NULL COMMENT '依据',
  allergy_status     VARCHAR(16)  NOT NULL COMMENT '读取沈组过敏史后的状态快照',
  status             VARCHAR(16)  NOT NULL COMMENT 'READY / FAILED',
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_ai_diagnosis_order (exam_order_id),
  KEY idx_ai_diagnosis_registration (registration_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检查完成后的 AI 诊断';

-- L9 药房叫号队列
CREATE TABLE pharmacy_queue (
  id               BIGINT       NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  prescription_no  VARCHAR(32)  NOT NULL COMMENT '沈组处方号',
  registration_id  BIGINT       NOT NULL COMMENT '挂号单',
  patient_id       BIGINT       NOT NULL COMMENT '患者',
  queue_number     INT          NOT NULL COMMENT '排队序号',
  queue_state      VARCHAR(16)  NOT NULL COMMENT 'WAITING / CALLING / SERVING / DONE',
  check_in_time    DATETIME(3)  NOT NULL COMMENT '沈组药房签到时间，重试不得重排',
  call_time        DATETIME(3)  NULL COMMENT '叫号时间',
  pharmacist_id    BIGINT       NULL COMMENT '叫号药师 doctorId',
  finish_time      DATETIME(3)  NULL COMMENT '完成时间',
  created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_pharmacy_queue_prescription (prescription_no),
  KEY idx_pharmacy_queue_state (queue_state, check_in_time),
  KEY idx_pharmacy_queue_registration (registration_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='药房叫号队列';

-- L10 AI 审方意见与药师最终决定
CREATE TABLE pharmacy_review (
  id               BIGINT         NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  prescription_no  VARCHAR(32)    NOT NULL COMMENT '处方号',
  registration_id  BIGINT         NOT NULL COMMENT '挂号单',
  patient_id       BIGINT         NOT NULL COMMENT '患者',
  pharmacist_id    BIGINT         NULL COMMENT '作出最终决定的药师 doctorId，AI 阶段可空',
  ai_suggestion    VARCHAR(16)    NOT NULL COMMENT 'AI 意见：PASS / REJECT / UNCHECKED',
  ai_remark        VARCHAR(1000)  NULL COMMENT 'AI 说明',
  allergy_status   VARCHAR(16)    NULL COMMENT '审方时过敏状态快照',
  final_decision   VARCHAR(16)    NULL COMMENT '药师最终决定：PASS / REJECT，未决定前为空',
  final_remark     VARCHAR(500)   NULL COMMENT '药师说明',
  reviewed_at      DATETIME(3)    NULL COMMENT '决定时间',
  created_at       DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_pharmacy_review_prescription (prescription_no, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 审方意见与药师最终决定';

-- L11 缴费后发药与扣库存记录
CREATE TABLE pharmacy_dispense (
  id               BIGINT       NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  prescription_no  VARCHAR(32)  NOT NULL COMMENT '处方号',
  registration_id  BIGINT       NOT NULL COMMENT '挂号单',
  patient_id       BIGINT       NOT NULL COMMENT '患者',
  pay_order_no     VARCHAR(32)  NOT NULL COMMENT '余组缴费单号',
  pay_status       VARCHAR(24)  NOT NULL COMMENT '发药前须为 PAID',
  pharmacist_id    BIGINT       NOT NULL COMMENT '发药药师 doctorId',
  dispensed_at     DATETIME(3)  NOT NULL COMMENT '发药时间',
  stock_deducted   TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否已扣库存',
  created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_pharmacy_dispense_prescription (prescription_no),
  KEY idx_pharmacy_dispense_pay (pay_order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='缴费后发药与扣库存记录';

CREATE TABLE pharmacy_dispense_item (
  id                    BIGINT         NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  dispense_id           BIGINT         NOT NULL COMMENT '发药记录',
  prescription_no       VARCHAR(32)    NOT NULL COMMENT '处方号',
  prescription_item_id  BIGINT         NOT NULL COMMENT '沈组处方行 ID',
  drug_id               BIGINT         NOT NULL COMMENT '药品',
  drug_name             VARCHAR(128)   NOT NULL COMMENT '药名快照',
  quantity              DECIMAL(12,3)  NOT NULL COMMENT '扣减数量',
  stock_before          DECIMAL(12,3)  NOT NULL COMMENT '扣减前库存',
  stock_after           DECIMAL(12,3)  NOT NULL COMMENT '扣减后库存',
  created_at            DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_dispense_item (dispense_id, prescription_item_id),
  KEY idx_dispense_item_drug (drug_id),
  CONSTRAINT fk_dispense_item_dispense FOREIGN KEY (dispense_id) REFERENCES pharmacy_dispense (id),
  CONSTRAINT fk_dispense_item_drug FOREIGN KEY (drug_id) REFERENCES drug_info (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='发药扣库存明细';

-- L13 AI 留痕
CREATE TABLE ai_invoke_log (
  id                 BIGINT       NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  scene              VARCHAR(32)  NOT NULL COMMENT 'ASSIGN / DIAGNOSIS / PHARMACY_REVIEW',
  biz_id             VARCHAR(64)  NOT NULL COMMENT '分诊 examRequestId，诊断 examOrderId，审方 prescriptionNo',
  request_id         VARCHAR(64)  NULL COMMENT '公共 AI requestId',
  registration_id    BIGINT       NULL COMMENT '挂号单',
  patient_id         BIGINT       NULL COMMENT '患者',
  request_summary    TEXT         NULL COMMENT '脱敏后的输入摘要',
  response_summary   TEXT         NULL COMMENT '输出摘要',
  success            TINYINT(1)   NOT NULL COMMENT '是否成功',
  error_message      VARCHAR(500) NULL COMMENT '失败原因',
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_ai_invoke_scene_biz (scene, biz_id),
  KEY idx_ai_invoke_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='分诊、诊断、审方 AI 留痕';

-- 写接口幂等
CREATE TABLE idempotency_record (
  id                BIGINT        NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  caller            VARCHAR(64)   NOT NULL COMMENT '调用身份',
  action            VARCHAR(64)   NOT NULL COMMENT '动作',
  idempotency_key   VARCHAR(64)   NOT NULL COMMENT 'Idempotency-Key',
  request_hash      VARCHAR(64)   NOT NULL COMMENT '请求摘要',
  response_body     TEXT          NULL COMMENT '首次成功响应',
  created_at        DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_idempotency (caller, action, idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='写接口幂等记录';

-- 功能端工作站账号（药房 / 检查检验分开登录）。账号由 ADMIN 创建，不存在公开的职工自助注册。
CREATE TABLE site_account (
  id                 BIGINT        NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  site               VARCHAR(16)   NOT NULL COMMENT 'PHARMACY 药房发药系统 / EXAM 检查检验系统',
  username           VARCHAR(32)   NOT NULL COMMENT '登录名',
  password_hash      VARCHAR(255)  NOT NULL COMMENT 'PBKDF2 密码摘要，不保存明文',
  display_name       VARCHAR(64)   NOT NULL COMMENT '显示名称',
  role_code          VARCHAR(16)   NOT NULL COMMENT 'ADMIN / PHARMACIST / EXAM_DOCTOR',
  doctor_id          BIGINT        NULL COMMENT '由管理员绑定的本组医生/药师业务 ID；ADMIN 为空',
  department_id      BIGINT        NULL COMMENT '绑定人员所属科室；ADMIN 为空',
  enabled            TINYINT(1)    NOT NULL DEFAULT 1 COMMENT '是否允许登录',
  created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_site_account_username (site, username),
  KEY idx_site_account_doctor (site, doctor_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='功能端工作站账号';

CREATE TABLE site_account_session (
  id                 BIGINT        NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  token_hash         CHAR(64)      NOT NULL COMMENT '随机会话令牌的 SHA-256 摘要',
  account_id         BIGINT        NOT NULL COMMENT 'site_account.id',
  site               VARCHAR(16)   NOT NULL COMMENT 'PHARMACY / EXAM',
  expires_at         DATETIME(3)   NOT NULL COMMENT '会话过期时间 UTC',
  created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_site_account_session_token (token_hash),
  KEY idx_site_account_session_account (account_id),
  KEY idx_site_account_session_expiry (expires_at),
  CONSTRAINT fk_site_account_session_account FOREIGN KEY (account_id) REFERENCES site_account (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='功能端工作站会话';
