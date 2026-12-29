-- 在已选定的李组数据库中执行（新装和升级均在基础表之后）。重复运行不重置权限或队列。
SET @li_scope_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='exam_doctor' AND column_name='triage_scope'),
    'SELECT 1', 'ALTER TABLE exam_doctor ADD COLUMN triage_scope VARCHAR(16) NOT NULL DEFAULT ''DEPARTMENT'' COMMENT ''DEPARTMENT 本科室 / ALL 全检查科室分诊''');
PREPARE li_scope_stmt FROM @li_scope_ddl;
EXECUTE li_scope_stmt;
DEALLOCATE PREPARE li_scope_stmt;

CREATE TABLE IF NOT EXISTS exam_triage_queue (
    id BIGINT NOT NULL PRIMARY KEY,
    patient_id BIGINT NOT NULL,
    registration_id BIGINT NOT NULL,
    exam_order_id BIGINT NOT NULL,
    pay_order_no VARCHAR(32) NOT NULL,
    queue_date DATE NOT NULL,
    queue_number INT NOT NULL,
    check_in_time DATETIME(3) NOT NULL,
    triage_status VARCHAR(16) NOT NULL DEFAULT 'WAITING',
    triage_doctor_id BIGINT NULL,
    triage_time DATETIME(3) NULL,
    submit_status VARCHAR(16) NOT NULL DEFAULT 'NOT_SUBMITTED',
    submit_doctor_id BIGINT NULL,
    submit_time DATETIME(3) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uq_triage_pay (pay_order_no),
    UNIQUE KEY uq_triage_order (exam_order_id),
    UNIQUE KEY uq_triage_number (queue_date,queue_number),
    KEY ix_triage_wait (triage_status,check_in_time,id),
    KEY ix_triage_patient (patient_id,registration_id),
    CONSTRAINT ck_triage_state CHECK(triage_status IN ('WAITING','TRIAGING','PARTIAL','ASSIGNED','CANCELLED')),
    CONSTRAINT ck_submit_state CHECK(submit_status IN ('NOT_SUBMITTED','SUBMITTING','SUBMITTED','FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='每张已签到检查缴费单一条统一分诊记录';
