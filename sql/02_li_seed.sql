-- CareLink 李组演示数据
-- 科室、医生 ID 仅作跨组引用占位，需与余组实际档案对齐后替换
-- 主键由脚本显式写入。生产环境插入须由服务端 ASSIGN_ID 生成，不能依赖数据库自增

USE carelink_li;

INSERT INTO exam_doctor (id, doctor_id, department_id, on_duty, service_zone) VALUES
(1, 31, 20, 1, '放射区'),
(2, 32, 20, 1, '超声区'),
(3, 33, 21, 1, '检验区'),
(4, 34, 20, 0, '放射区');

INSERT INTO pharmacist (id, doctor_id, department_id, on_duty) VALUES
(1, 41, 30, 1),
(2, 42, 30, 0);

INSERT INTO medical_technology
(id, tech_code, tech_name, tech_type, tech_price, tech_format, price_type, required_equip_type, department_id, enabled)
VALUES
(21, 'LAB-CBC', '血常规', 'INSPECTION', 25.00, '静脉血', 'LAB_FEE', '血常规窗口', 21, 1),
(35, 'CHK-CT-CHEST', '胸部CT平扫', 'CHECK', 280.00, '平扫', 'EXAM_FEE', 'CT', 20, 1),
(36, 'CHK-US-ABD', '腹部超声', 'CHECK', 120.00, '常规', 'EXAM_FEE', '超声', 20, 1);

INSERT INTO medical_equipment
(id, equip_code, equip_name, equip_type, equip_state, on_duty, duty_doctor_id, department_id, service_zone, location, enabled)
VALUES
(11, 'CT-01', 'CT 1号机', 'CT', 'IDLE', 1, 31, 20, '放射区', '医技楼 1F-CT1', 1),
(12, 'CT-02', 'CT 2号机', 'CT', 'BUSY', 1, 31, 20, '放射区', '医技楼 1F-CT2', 1),
(13, 'CT-03', 'CT 3号机', 'CT', 'MAINTENANCE', 0, NULL, 20, '放射区', '医技楼 1F-CT3', 1),
(14, 'US-01', '超声 1号机', '超声', 'IDLE', 0, NULL, 20, '超声区', '医技楼 2F-US1', 1),
(15, 'LAB-01', '血常规窗口', '血常规窗口', 'IDLE', 1, 33, 21, '检验区', '检验科 1号窗', 1);

INSERT INTO tech_equipment_rel (id, medical_technology_id, equipment_id, enabled) VALUES
(101, 35, 11, 1),
(102, 35, 12, 1),
(103, 35, 13, 1),
(104, 36, 14, 1),
(105, 21, 15, 1);

INSERT INTO drug_info
(id, drug_code, drug_name, drug_format, drug_unit, manufacturer, drug_price, stock_quantity, stock_warning, substitute_group, usage_notice, enabled)
VALUES
(5, 'DRUG-AMX', '阿莫西林胶囊', '0.25g*24粒', '盒', '示例制药', 18.50, 120.000, 20.000, 'PENICILLIN', '青霉素过敏者禁用', 1),
(6, 'DRUG-CEF', '头孢克肟胶囊', '0.1g*6粒', '盒', '示例制药', 22.00, 80.000, 15.000, 'CEPHALOSPORIN', '头孢过敏者慎用', 1),
(7, 'DRUG-IBU', '布洛芬缓释胶囊', '0.3g*20粒', '盒', '示例制药', 16.80, 8.000, 10.000, 'NSAID', '消化道溃疡者慎用', 1);

INSERT INTO drug_interaction (id, drug_id_a, drug_id_b, severity, description, enabled) VALUES
(201, 5, 7, 'MILD', '青霉素类与部分解热镇痛药联用时需观察胃肠道反应', 1);
