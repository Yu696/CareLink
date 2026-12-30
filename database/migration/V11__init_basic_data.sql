-- 字典主键由迁移保留。科室、班次与价格用于单院实训，可由管理员后续调整。
INSERT INTO sys_role (id, role_code, role_name) VALUES
    (101, 'ADMIN', '管理员'),
    (102, 'PATIENT', '患者'),
    (103, 'DOCTOR', '临床医生'),
    (104, 'EXAM_DOCTOR', '检查检验医生'),
    (105, 'NURSE', '护士'),
    (106, 'PHARMACIST', '药师'),
    (107, 'RESIDENT', '住院医师'),
    (108, 'ATTENDING', '主治医师'),
    (109, 'CHIEF', '主任医师'),
    (110, 'HEAD_NURSE', '护士长'),
    (111, 'QC_OFFICER', '质控人员');

INSERT INTO department (id, department_code, department_name, service_scope, keywords, sort_order) VALUES
    (201, 'INTERNAL', '普通内科', '内科门诊', JSON_ARRAY('内科'), 10),
    (202, 'SURGERY', '普通外科', '外科门诊', JSON_ARRAY('外科'), 20),
    (203, 'PEDIATRICS', '儿科', '儿童门诊', JSON_ARRAY('儿童','儿科'), 30),
    (204, 'LAB', '检验科', NULL, JSON_ARRAY(), 40),
    (205, 'IMAGING', '医学影像科', NULL, JSON_ARRAY(), 50),
    (206, 'PHARMACY', '门诊药房', NULL, JSON_ARRAY(), 60);

INSERT INTO registration_level (id, level_code, registration_level_name, registration_fee, sort_order) VALUES
    (301, 'NORMAL', '普通号', 10.00, 10),
    (302, 'EXPERT', '专家号', 30.00, 20),
    (303, 'SPECIAL', '特需号', 60.00, 30);

INSERT INTO clinic_room (id, department_id, code, name, location, sort_order) VALUES
    (401, 201, 'M101', '内科一诊室', '门诊一楼 101', 10),
    (402, 202, 'M102', '外科一诊室', '门诊一楼 102', 20),
    (403, 203, 'M103', '儿科一诊室', '门诊一楼 103', 30);

-- 模板为医院当地时间，实际排班时间点用 UTC 保存。
INSERT INTO shift_period (id, code, name, start_time, end_time, cross_day, sort_order) VALUES
    (501, 'AM', '上午', '08:00:00', '12:00:00', 0, 10),
    (502, 'PM', '下午', '14:00:00', '17:00:00', 0, 20);
