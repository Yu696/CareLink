-- 门诊医生任务（v1.5）：医嘱主表增加门诊/缴费字段，新增处方头表（第 40 张表）。
-- 不使用 ON UPDATE CURRENT_TIMESTAMP，避免 H2 MODE=MySQL 拒绝；更新时间由应用写入。
ALTER TABLE `inpatient_order` MODIFY COLUMN `encounter_id` BIGINT NULL COMMENT '住院记录ID（住院必填；门诊为空）';
ALTER TABLE `inpatient_order` ADD COLUMN `case_type` VARCHAR(16) NOT NULL DEFAULT 'INPATIENT' COMMENT '病例类型：INPATIENT/OUTPATIENT';
ALTER TABLE `inpatient_order` ADD COLUMN `registration_id` BIGINT NULL COMMENT '门诊挂号ID（门诊必填）';
ALTER TABLE `inpatient_order` ADD COLUMN `clinical_diagnosis` VARCHAR(1000) NULL COMMENT '临床诊断（检查/检验申请）';
ALTER TABLE `inpatient_order` ADD COLUMN `purpose` VARCHAR(500) NULL COMMENT '检查/检验目的';
ALTER TABLE `inpatient_order` ADD COLUMN `remark` VARCHAR(500) NULL COMMENT '申请备注';
ALTER TABLE `inpatient_order` ADD COLUMN `pay_order_no` VARCHAR(32) NULL COMMENT '公共缴费单号';
ALTER TABLE `inpatient_order` ADD COLUMN `pay_status` VARCHAR(24) NULL COMMENT '缴费状态：PENDING_PAYMENT/PAID/CLOSED/REFUNDED';
ALTER TABLE `inpatient_order` ADD COLUMN `payer_user_id` BIGINT NULL COMMENT '付款账号ID（患者或授权代办，禁止医生账号）';
ALTER TABLE `inpatient_order` ADD COLUMN `pay_amount` DECIMAL(12,2) NULL COMMENT '应付金额快照';
ALTER TABLE `inpatient_order` ADD COLUMN `paid_at` DATETIME(3) NULL COMMENT '付款完成时间（UTC）';
CREATE INDEX `idx_order_registration_status` ON `inpatient_order` (`registration_id`, `status`);
CREATE INDEX `idx_order_pay_status` ON `inpatient_order` (`pay_status`);
ALTER TABLE `inpatient_order` MODIFY COLUMN `order_type` VARCHAR(16) NOT NULL COMMENT '类型：LONG/STAT/PRN/ONCE';
ALTER TABLE `inpatient_order` MODIFY COLUMN `status` VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '状态：DRAFT/PENDING_PAYMENT/PENDING_VERIFY/ACTIVE/RETURNED/STOPPED/COMPLETED/CANCELLED';

CREATE TABLE IF NOT EXISTS `prescription` (
  `id` BIGINT NOT NULL COMMENT '主键ID（服务生成）',
  `prescription_no` VARCHAR(32) NOT NULL COMMENT '处方号（服务生成，CF 前缀）',
  `order_id` BIGINT NOT NULL COMMENT '医嘱/处方明细主表ID',
  `registration_id` BIGINT NOT NULL COMMENT '挂号单ID',
  `patient_id` BIGINT NOT NULL COMMENT '患者ID',
  `doctor_id` BIGINT NOT NULL COMMENT '处方医生ID',
  `department_id` BIGINT NOT NULL COMMENT '科室ID',
  `diagnosis` VARCHAR(1000) NULL COMMENT '处方诊断快照',
  `status` VARCHAR(24) NOT NULL DEFAULT 'SUBMITTED' COMMENT '状态：SUBMITTED/REVIEWED/DISPENSED/COMPLETED/CANCELLED',
  `review_risk_level` VARCHAR(32) NULL COMMENT '审核风险等级',
  `review_result` VARCHAR(500) NULL COMMENT '审核结果',
  `review_suggestion` VARCHAR(1000) NULL COMMENT '审核建议',
  `reviewed_by` BIGINT NULL COMMENT '审核人ID',
  `reviewed_at` DATETIME(3) NULL COMMENT '审核时间（UTC）',
  `dispensed_by` BIGINT NULL COMMENT '发药人ID',
  `dispensed_at` DATETIME(3) NULL COMMENT '发药时间（UTC）',
  `created_by` BIGINT NULL COMMENT '创建人ID',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_by` BIGINT NULL COMMENT '更新人ID',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  `version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prescription_no` (`prescription_no`),
  UNIQUE KEY `uk_prescription_order` (`order_id`),
  KEY `idx_prescription_registration` (`registration_id`, `status`),
  KEY `idx_prescription_patient` (`patient_id`, `created_at`),
  KEY `idx_prescription_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门诊处方头表：明细复用 order_item；审核/发药字段供后续公共药房接入。';
