-- 仅用于空白实训环境。请用 load_demo.py 注入哈希，一次事务写入。客户端遇错必须停止。
SET SESSION time_zone = '+00:00';
SET @visit = DATE(UTC_TIMESTAMP() + INTERVAL 8 HOUR) + INTERVAL 1 DAY;
SET @monday = DATE_SUB(@visit, INTERVAL WEEKDAY(@visit) DAY);
SET @am_utc = TIMESTAMP(@visit,'08:00:00') - INTERVAL 8 HOUR;
START TRANSACTION;

INSERT INTO sys_user (id, username, password, real_name) VALUES
 (1001,'demo_admin',    @hash_demo_admin,    '演示管理员'),
 (1002,'demo_patient',  @hash_demo_patient,  '演示患者甲'),
 (1003,'demo_doctor',   @hash_demo_doctor,   '演示内科医生'),
 (1004,'demo_surgeon',  @hash_demo_surgeon,  '演示外科医生'),
 (1005,'demo_exam',     @hash_demo_exam,     '演示检查医生'),
 (1006,'demo_pharmacy', @hash_demo_pharmacy, '演示药师'),
 (1007,'demo_nurse',    @hash_demo_nurse,    '演示护士');

INSERT INTO sys_user_role (id,user_id,role_id) VALUES
 (1101,1001,101),(1102,1002,102),
 (1103,1003,103),(1104,1003,108),(1105,1003,104),
 (1106,1004,103),(1107,1004,109),
 (1108,1005,104),(1109,1006,106),(1110,1007,105);

INSERT INTO patient (id,patient_no,patient_name,gender,birth_date) VALUES
 (2001,'DEMO-P001','演示患者甲','FEMALE','1998-05-16'),
 (2002,'DEMO-P002','演示患者乙','MALE','2001-10-11');
-- 第二人未授权，供越权拒绝场景使用。
INSERT INTO user_patient_relation (id,user_id,patient_id,relation_type,is_default,status,verified_at,verified_by)
VALUES (2101,1002,2001,'SELF',1,'ACTIVE',UTC_TIMESTAMP(3),1001);

INSERT INTO doctor (id,user_id,employee_no,gender,title,specialty,specialty_tags) VALUES
 (3001,1003,'DEMO-D001','FEMALE','主治医师','内科门诊',JSON_ARRAY('内科')),
 (3002,1004,'DEMO-D002','MALE','主任医师','外科门诊',JSON_ARRAY('外科')),
 (3003,1005,'DEMO-E001','UNKNOWN','检验师','检查检验',JSON_ARRAY('检验')),
 (3004,1006,'DEMO-PH01','UNKNOWN','药师','门诊药房',JSON_ARRAY('药房'));
INSERT INTO doctor_department (id,doctor_id,department_id,is_primary,outpatient_enabled) VALUES
 (3101,3001,201,1,1),(3102,3001,204,0,0),
 (3103,3002,202,1,1),(3104,3003,204,1,0),(3105,3004,206,1,0);
INSERT INTO nurse (id,user_id,employee_no,department_id,nurse_type,gender,title)
VALUES (3201,1007,'DEMO-N001',201,'BOTH','UNKNOWN','护士');

INSERT INTO week_plan (id,department_id,week_code,start_date,end_date,source_type,status,published_at,published_by,created_by)
VALUES
 (4001,201,DATE_FORMAT(@visit,'%x-W%v'),@monday,@monday + INTERVAL 6 DAY,'MANUAL','PUBLISHED',UTC_TIMESTAMP(3),1001,1001),
 (4002,202,DATE_FORMAT(@visit,'%x-W%v'),@monday,@monday + INTERVAL 6 DAY,'MANUAL','PUBLISHED',UTC_TIMESTAMP(3),1001,1001);

INSERT INTO schedule (id,week_plan_id,doctor_id,department_id,room_id,shift_period_id,work_date,
 start_time,end_time,slot_duration_minutes,capacity_per_slot,registration_level_id,
 registration_level_name,registration_fee,status,created_by)
SELECT d.id,d.plan,d.doctor,d.dept,d.room,501,@visit,@am_utc,@am_utc + INTERVAL 4 HOUR,15,1,
 l.id,l.registration_level_name,l.registration_fee,'PUBLISHED',1001
FROM (SELECT 4101 id,4001 plan,3001 doctor,201 dept,401 room,301 level_id
      UNION ALL SELECT 4102,4002,3002,202,402,302) d
JOIN registration_level l ON l.id=d.level_id;

INSERT INTO schedule_slot (id,schedule_id,start_time,end_time,capacity)
WITH RECURSIVE slot_no(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM slot_no WHERE n<15)
SELECT 5001 + 16*(s.id-4101) + n,s.id,
 TIMESTAMPADD(MINUTE,15*n,s.start_time),TIMESTAMPADD(MINUTE,15*(n+1),s.start_time),s.capacity_per_slot
FROM schedule s CROSS JOIN slot_no WHERE s.id IN (4101,4102);
COMMIT;
SELECT @visit AS visit_date, COUNT(*) AS slots FROM schedule_slot WHERE schedule_id IN (4101,4102);
