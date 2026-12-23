-- 若已按 develop 原稿建表，可用本脚本把 medical_equipment.on_duty 迁移为 state
-- 执行前请确认当前库仍保留 on_duty 列

USE carelink_li;

ALTER TABLE medical_equipment
  ADD COLUMN state VARCHAR(16) NULL COMMENT 'AVAILABLE 可用 / OFF_DUTY 未在岗 / MAINTENANCE 维修' AFTER equip_state;

UPDATE medical_equipment
SET state = CASE
  WHEN equip_state = 'MAINTENANCE' THEN 'MAINTENANCE'
  WHEN on_duty = 1 THEN 'AVAILABLE'
  ELSE 'OFF_DUTY'
END
WHERE state IS NULL;

ALTER TABLE medical_equipment
  MODIFY COLUMN state VARCHAR(16) NOT NULL DEFAULT 'OFF_DUTY' COMMENT '对外状态：AVAILABLE 可用 / OFF_DUTY 未在岗 / MAINTENANCE 维修';

ALTER TABLE medical_equipment
  ADD CONSTRAINT chk_medical_equipment_state CHECK (state IN ('AVAILABLE', 'OFF_DUTY', 'MAINTENANCE'));

ALTER TABLE medical_equipment
  DROP COLUMN on_duty;

ALTER TABLE medical_equipment
  ADD KEY idx_medical_equipment_type_state (equip_type, state, enabled);
