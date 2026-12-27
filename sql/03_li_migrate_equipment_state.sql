-- 若库中已按上一版脚本建出 medical_equipment.state，用本脚本改回 on_duty
-- 执行前请确认当前库仍保留 state 列，且尚未恢复 on_duty

USE carelink_li;

ALTER TABLE medical_equipment
  ADD COLUMN on_duty TINYINT(1) NULL COMMENT '是否在岗：0否 1是' AFTER equip_state;

UPDATE medical_equipment
SET on_duty = CASE
  WHEN state = 'AVAILABLE' THEN 1
  ELSE 0
END,
    equip_state = CASE
  WHEN state = 'MAINTENANCE' THEN 'MAINTENANCE'
  ELSE equip_state
END
WHERE on_duty IS NULL;

ALTER TABLE medical_equipment
  MODIFY COLUMN on_duty TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否在岗：0否 1是';

ALTER TABLE medical_equipment
  DROP INDEX idx_medical_equipment_type_state;

ALTER TABLE medical_equipment
  DROP CHECK chk_medical_equipment_state;

ALTER TABLE medical_equipment
  DROP COLUMN state;

ALTER TABLE medical_equipment
  ADD KEY idx_medical_equipment_type_duty (equip_type, on_duty, enabled);
