-- 已按 v1.0 脚本建表、主键仍为 AUTO_INCREMENT 时执行
-- 本脚本只去掉自增，不删表、不改已有主键值
-- 新库请直接执行 sql/01_li_schema.sql 或 sql/04_li_schema_deploy.sql，不必再跑本脚本
-- 若库中仍有 medical_equipment.state，先执行 sql/03_li_migrate_equipment_state.sql
-- medical_technology.id、medical_equipment.id、drug_info.id、pharmacy_dispense.id 被外键引用
-- MySQL 在 FOREIGN_KEY_CHECKS=1 时会报 ERROR 1833，因此修改主键列前临时关闭外键检查

USE carelink_li;

SET FOREIGN_KEY_CHECKS = 0;

ALTER TABLE exam_doctor
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE pharmacist
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成，不对外作为 pharmacistId';
ALTER TABLE medical_technology
  MODIFY COLUMN id BIGINT NOT NULL COMMENT 'medicalTechnologyId，服务端 ASSIGN_ID 生成';
ALTER TABLE medical_equipment
  MODIFY COLUMN id BIGINT NOT NULL COMMENT 'equipmentId，服务端 ASSIGN_ID 生成';
ALTER TABLE tech_equipment_rel
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE drug_info
  MODIFY COLUMN id BIGINT NOT NULL COMMENT 'drugId，服务端 ASSIGN_ID 生成';
ALTER TABLE drug_interaction
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE exam_execution
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE exam_queue
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE ai_diagnosis_advice
  MODIFY COLUMN id BIGINT NOT NULL COMMENT 'adviceId，服务端 ASSIGN_ID 生成';
ALTER TABLE pharmacy_queue
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE pharmacy_review
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE pharmacy_dispense
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE pharmacy_dispense_item
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE ai_invoke_log
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';
ALTER TABLE idempotency_record
  MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成';

SET FOREIGN_KEY_CHECKS = 1;
