-- 仅用于与余组 demo_data.sql 一致的演示环境，先核对 COM-09。不存在对应记录时禁止猜测或插入。
UPDATE exam_doctor SET triage_scope='ALL'
WHERE doctor_id=3003 AND department_id=204 AND triage_scope='DEPARTMENT';
SELECT doctor_id,department_id,triage_scope FROM exam_doctor WHERE doctor_id=3003 AND department_id=204;
