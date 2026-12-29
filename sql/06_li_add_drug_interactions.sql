-- CareLink 李组 · 药品相互作用知识增量
-- 仅补两对审方知识：阿莫西林(5)+头孢克肟(6)、头孢克肟(6)+布洛芬(7)
-- 严重程度与说明按组长确认的增量资料写入，仅用于知识库录入，不是临床诊疗建议
-- 可重复执行：药对已存在则跳过；不 UPDATE、不覆盖已有记录，也不改动 5+7 现有行
-- 已有库执行本脚本即可；不要重跑 sql/02_li_seed.sql
-- 主键显式写入。业务插入仍由服务端 ASSIGN_ID 生成

USE carelink_li;

INSERT INTO drug_interaction (id, drug_id_a, drug_id_b, severity, description, enabled)
SELECT 202, 5, 6, 'MODERATE',
       '二者同属β-内酰胺类，无直接药代动力学相互作用；存在β-内酰胺交叉过敏风险，青霉素严重速发型过敏史者风险更高；通常不推荐常规联用，联用可增加胃肠道不良反应、菌群失调及细菌耐药风险，仅在特定严重感染、药敏支持时由医生评估使用。',
       1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1
  FROM drug_interaction
  WHERE drug_id_a = 5
    AND drug_id_b = 6
);

INSERT INTO drug_interaction (id, drug_id_a, drug_id_b, severity, description, enabled)
SELECT 203, 6, 7, 'MODERATE',
       '无特异性药物相互作用；联用可叠加胃肠道刺激，增加胃痛、腹泻风险；脱水、肾功能异常人群联用可升高肾损伤风险；布洛芬可能掩盖感染发热体征，需在医师评估下合用并监测。',
       1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1
  FROM drug_interaction
  WHERE drug_id_a = 6
    AND drug_id_b = 7
);
