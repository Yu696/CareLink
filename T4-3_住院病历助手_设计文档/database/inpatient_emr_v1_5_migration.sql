-- ============================================================
-- inpatient_emr v1.5：门诊医生签到/叫号/检查/检验/处方增量迁移脚本（v1.4 -> v1.5）
-- 适用前提：已完成 v1.4 全量/增量迁移（39 张表），并保留现有住院数据。
-- 数据库变更：inpatient_order 增加门诊与缴费字段；新增第 40 张表 prescription。
-- 说明：
--   1. 签到、叫号、缴费分别调用余组挂号与公共缴费接口，本库不新增签到/叫号/支付表；
--   2. 检查/检验/处方明细复用 order_item，不新增 prescription_item；
--   3. 本脚本只改住院病历助手自有 schema，不修改余组 registration、public payment 等外部表。
-- ============================================================
SET NAMES utf8mb4;

-- 1. 医生医嘱/申请单主表：支持门诊病例与检查/检验缴费门禁
ALTER TABLE `inpatient_order`
  MODIFY COLUMN `encounter_id` BIGINT NULL COMMENT '住院记录ID（住院必填；门诊为空）',
  ADD COLUMN `case_type` VARCHAR(16) NOT NULL DEFAULT 'INPATIENT' COMMENT '病例类型：INPATIENT/OUTPATIENT',
  ADD COLUMN `registration_id` BIGINT NULL COMMENT '门诊挂号ID（门诊必填）',
  ADD COLUMN `clinical_diagnosis` VARCHAR(1000) NULL COMMENT '临床诊断（检查/检验申请）',
  ADD COLUMN `purpose` VARCHAR(500) NULL COMMENT '检查/检验目的',
  ADD COLUMN `remark` VARCHAR(500) NULL COMMENT '申请备注',
  ADD COLUMN `pay_order_no` VARCHAR(32) NULL COMMENT '公共缴费单号',
  ADD COLUMN `pay_status` VARCHAR(24) NULL COMMENT '缴费状态：PENDING_PAYMENT/PAID/CLOSED/REFUNDED',
  ADD COLUMN `payer_user_id` BIGINT NULL COMMENT '付款账号ID（患者或授权代办，禁止医生账号）',
  ADD COLUMN `pay_amount` DECIMAL(12,2) NULL COMMENT '应付金额快照',
  ADD COLUMN `paid_at` DATETIME(3) NULL COMMENT '付款完成时间（UTC）',
  ADD KEY `idx_order_registration_status` (`registration_id`, `status`),
  ADD KEY `idx_order_pay_status` (`pay_status`);

ALTER TABLE `inpatient_order`
  MODIFY COLUMN `order_type` VARCHAR(16) NOT NULL COMMENT '类型：LONG/STAT/PRN/ONCE',
  MODIFY COLUMN `status` VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '状态：DRAFT/PENDING_PAYMENT/PENDING_VERIFY/ACTIVE/RETURNED/STOPPED/COMPLETED/CANCELLED';

-- 2. 处方头表（第 40 张表；明细继续使用 order_item）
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
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  `version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prescription_no` (`prescription_no`),
  UNIQUE KEY `uk_prescription_order` (`order_id`),
  KEY `idx_prescription_registration` (`registration_id`, `status`),
  KEY `idx_prescription_patient` (`patient_id`, `created_at`),
  KEY `idx_prescription_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门诊处方头表：明细复用 order_item；审核/发药字段供后续公共药房接入。';
