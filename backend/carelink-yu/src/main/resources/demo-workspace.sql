-- H2 fixtures for the offline demo. Production uses the unmodified MySQL migrations.
CREATE TABLE patient (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    patient_no VARCHAR(32) NOT NULL,
    patient_name VARCHAR(50) NOT NULL,
    gender VARCHAR(16) NOT NULL,
    birth_date DATE NULL,
    id_card VARCHAR(512) NULL,
    phone VARCHAR(20) NULL,
    address VARCHAR(255) NULL,
    emergency_contact VARCHAR(50) NULL,
    emergency_phone VARCHAR(20) NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    deleted TINYINT NOT NULL DEFAULT 0,
    insurance_type VARCHAR(24) NULL,
    PRIMARY KEY (id),
    UNIQUE (patient_no)
);
CREATE TABLE user_patient_relation (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    user_id BIGINT NOT NULL,
    patient_id BIGINT NOT NULL,
    relation_type VARCHAR(16) NOT NULL,
    is_default TINYINT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    verified_at DATETIME(3) NULL,
    verified_by BIGINT NULL,
    PRIMARY KEY (id),
    UNIQUE (user_id, patient_id)
);
CREATE TABLE department (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    department_code VARCHAR(32) NOT NULL,
    department_name VARCHAR(100) NOT NULL,
    parent_id BIGINT NULL,
    description TEXT NULL,
    service_scope TEXT NULL,
    keywords VARCHAR(1000000) NOT NULL DEFAULT '[]',
    location VARCHAR(200) NULL,
    phone VARCHAR(20) NULL,
    sort_order INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (department_code)
);
CREATE TABLE doctor (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    user_id BIGINT NOT NULL,
    employee_no VARCHAR(32) NOT NULL,
    gender VARCHAR(16) NOT NULL,
    title VARCHAR(50) NULL,
    specialty TEXT NULL,
    specialty_tags VARCHAR(1000000) NOT NULL DEFAULT '[]',
    introduction TEXT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (user_id),
    UNIQUE (employee_no)
);
CREATE TABLE doctor_department (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    doctor_id BIGINT NOT NULL,
    department_id BIGINT NOT NULL,
    is_primary TINYINT NOT NULL DEFAULT 0,
    outpatient_enabled TINYINT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    PRIMARY KEY (id),
    UNIQUE (doctor_id, department_id)
);
CREATE TABLE nurse (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    user_id BIGINT NOT NULL,
    employee_no VARCHAR(32) NOT NULL,
    department_id BIGINT NOT NULL,
    nurse_type VARCHAR(16) NOT NULL,
    gender VARCHAR(16) NOT NULL,
    title VARCHAR(50) NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (user_id),
    UNIQUE (employee_no)
);
CREATE TABLE sys_file (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    original_name VARCHAR(255) NOT NULL,
    storage_name VARCHAR(128) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    file_size BIGINT NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    biz_type VARCHAR(32) NOT NULL,
    biz_id BIGINT NULL,
    uploader_id BIGINT NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (storage_name)
);
CREATE TABLE triage_session (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    session_no VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    patient_id BIGINT NOT NULL,
    title VARCHAR(100) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'CREATED',
    current_round INT NOT NULL DEFAULT 0,
    input_version INT NOT NULL DEFAULT 0,
    confirmed_version INT NULL,
    latest_result_id BIGINT NULL,
    last_message_time DATETIME(3) NULL,
    end_time DATETIME(3) NULL,
    version INT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (session_no)
);
CREATE TABLE triage_message (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    session_id BIGINT NOT NULL,
    client_message_id VARCHAR(64) NULL,
    sequence_no INT NOT NULL,
    reply_to_id BIGINT NULL,
    role VARCHAR(32) NOT NULL,
    message_type VARCHAR(32) NOT NULL,
    content TEXT NULL,
    extra_data VARCHAR(1000000) NULL,
    ai_request_id VARCHAR(64) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'GENERATING',
    error_code VARCHAR(48) NULL,
    PRIMARY KEY (id),
    UNIQUE (session_id, sequence_no),
    UNIQUE (session_id, client_message_id)
);
CREATE TABLE triage_symptom (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    session_id BIGINT NOT NULL,
    message_id BIGINT NULL,
    symptom_code VARCHAR(64) NULL,
    symptom_name VARCHAR(100) NOT NULL,
    body_part VARCHAR(100) NULL,
    duration VARCHAR(100) NULL,
    severity VARCHAR(50) NULL,
    frequency VARCHAR(50) NULL,
    description VARCHAR(500) NULL,
    is_primary TINYINT NOT NULL DEFAULT 0,
    presence_status VARCHAR(32) NOT NULL,
    source_type VARCHAR(32) NOT NULL,
    confirmed TINYINT NOT NULL DEFAULT 0,
    confirmed_at DATETIME(3) NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);
CREATE TABLE triage_risk_record (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    session_id BIGINT NOT NULL,
    input_version INT NOT NULL DEFAULT 0,
    message_id BIGINT NULL,
    risk_level VARCHAR(32) NOT NULL,
    detection_source VARCHAR(32) NOT NULL,
    rule_code VARCHAR(64) NULL,
    rule_version VARCHAR(64) NULL,
    warning_content TEXT NULL,
    action_type VARCHAR(32) NOT NULL,
    acknowledged_at DATETIME(3) NULL,
    PRIMARY KEY (id)
);
CREATE TABLE triage_result (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    session_id BIGINT NOT NULL,
    result_version INT NOT NULL,
    input_version INT NOT NULL DEFAULT 0,
    chief_complaint VARCHAR(500) NULL,
    symptom_snapshot VARCHAR(1000000) NOT NULL,
    symptom_summary TEXT NULL,
    triage_summary TEXT NULL,
    urgency_level VARCHAR(32) NOT NULL,
    risk_record_id BIGINT NOT NULL,
    visit_advice TEXT NULL,
    precautions TEXT NULL,
    result_status VARCHAR(32) NOT NULL DEFAULT 'GENERATING',
    ai_request_id VARCHAR(64) NULL,
    model_version VARCHAR(100) NULL,
    prompt_version VARCHAR(64) NULL,
    expires_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    UNIQUE (session_id, result_version)
);
CREATE TABLE triage_department_recommend (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    result_id BIGINT NOT NULL,
    department_id BIGINT NOT NULL,
    department_name VARCHAR(100) NOT NULL,
    recommend_rank INT NOT NULL,
    recommend_reason VARCHAR(1000) NOT NULL,
    match_score DECIMAL(5,2) NULL,
    PRIMARY KEY (id),
    UNIQUE (result_id, department_id),
    UNIQUE (result_id, recommend_rank)
);
CREATE TABLE triage_doctor_recommend (
    id BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    result_id BIGINT NOT NULL,
    department_id BIGINT NOT NULL,
    doctor_id BIGINT NOT NULL,
    doctor_name VARCHAR(100) NOT NULL,
    doctor_title VARCHAR(50) NULL,
    recommend_rank INT NOT NULL,
    recommend_reason VARCHAR(1000) NOT NULL,
    match_score DECIMAL(5,2) NULL,
    PRIMARY KEY (id),
    UNIQUE (result_id, department_id, doctor_id),
    UNIQUE (result_id, department_id, recommend_rank)
);
CREATE TABLE import_record(id BIGINT PRIMARY KEY, file_url VARCHAR(500));
INSERT INTO patient(id,patient_no,patient_name,gender,birth_date,status) VALUES (2001,'P001','演示就诊人','UNKNOWN','1999-01-01','ENABLED');
INSERT INTO user_patient_relation(id,user_id,patient_id,relation_type,status,is_default,verified_by,verified_at)
VALUES (2101,1002,2001,'SELF','ACTIVE',1,1001,CURRENT_TIMESTAMP);
INSERT INTO department(id,department_code,department_name,status) VALUES (201,'D201','内科','ENABLED');
INSERT INTO doctor(id,user_id,employee_no,gender,title,status) VALUES(3001,1003,'TEST-01','FEMALE','主治医师','ACTIVE');
INSERT INTO doctor_department(id,doctor_id,department_id,is_primary,outpatient_enabled,status)
VALUES(3101,3001,201,1,1,'ENABLED');
UPDATE department SET service_scope='呼吸、消化及常见内科不适的初步评估' WHERE id=201;
UPDATE doctor SET specialty='呼吸与消化系统常见不适' WHERE id=3001;
CREATE TABLE notification (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, user_id BIGINT NOT NULL, title VARCHAR(100) NOT NULL,
    content VARCHAR(2000) NOT NULL, message_type VARCHAR(32) NOT NULL, biz_type VARCHAR(32) NOT NULL,
    biz_id BIGINT, is_read TINYINT DEFAULT 0, read_time TIMESTAMP(3)
);
CREATE TABLE registration_order (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, order_no VARCHAR(32) NOT NULL UNIQUE,
    idempotency_key VARCHAR(64) NOT NULL, user_id BIGINT NOT NULL, patient_id BIGINT NOT NULL,
    patient_name VARCHAR(50) NOT NULL, patient_phone VARCHAR(20), doctor_id BIGINT NOT NULL,
    doctor_name VARCHAR(100) NOT NULL, doctor_title VARCHAR(50), department_id BIGINT NOT NULL,
    department_name VARCHAR(100) NOT NULL, schedule_id BIGINT NOT NULL, slot_id BIGINT NOT NULL,
    room_id BIGINT NOT NULL, room_name VARCHAR(100) NOT NULL, shift_period_id BIGINT NOT NULL,
    registration_level_id BIGINT NOT NULL, registration_level_name VARCHAR(50) NOT NULL,
    registration_fee DECIMAL(10,2) NOT NULL, visit_date DATE NOT NULL, start_time TIMESTAMP(3) NOT NULL,
    end_time TIMESTAMP(3) NOT NULL, queue_no INT NOT NULL, pay_order_no VARCHAR(32),
    pay_status VARCHAR(32) DEFAULT 'UNPAID', refund_no VARCHAR(32), status VARCHAR(32) DEFAULT 'PENDING_PAYMENT',
    source_type VARCHAR(32) DEFAULT 'ONLINE', source_id BIGINT, selection_mode VARCHAR(32),
    previous_order_id BIGINT, cancel_reason VARCHAR(255), paid_at TIMESTAMP(3), refunded_at TIMESTAMP(3),
    checked_in_at TIMESTAMP(3), visit_finished_at TIMESTAMP(3), cancelled_at TIMESTAMP(3), version INT DEFAULT 0,
    UNIQUE(user_id, idempotency_key), UNIQUE(schedule_id, queue_no), UNIQUE(previous_order_id)
);
CREATE TABLE registration_waitlist (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, wait_no VARCHAR(32) NOT NULL UNIQUE,
    user_id BIGINT NOT NULL, patient_id BIGINT NOT NULL, patient_name VARCHAR(50) NOT NULL,
    patient_phone VARCHAR(20), schedule_id BIGINT NOT NULL, target_slot_id BIGINT, assigned_slot_id BIGINT,
    type VARCHAR(32) NOT NULL, status VARCHAR(32) DEFAULT 'QUEUING', remark VARCHAR(255),
    notified_at TIMESTAMP(3), expires_at TIMESTAMP(3), converted_registration_id BIGINT,
    audit_by BIGINT, audit_time TIMESTAMP(3), reject_reason VARCHAR(255), version INT DEFAULT 0
);
CREATE TABLE schedule_suspension (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, schedule_id BIGINT NOT NULL UNIQUE,
    reason VARCHAR(255) NOT NULL, affected_order_count INT NOT NULL, operator_id BIGINT NOT NULL
);
CREATE TABLE registration_level (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, level_code VARCHAR(32) NOT NULL,
    registration_level_name VARCHAR(50) NOT NULL, registration_fee DECIMAL(10,2) NOT NULL,
    description VARCHAR(255), sort_order INT DEFAULT 0, status VARCHAR(16) DEFAULT 'ENABLED',
    deleted TINYINT DEFAULT 0
);
CREATE TABLE clinic_room (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, department_id BIGINT NOT NULL, code VARCHAR(32) NOT NULL,
    name VARCHAR(100) NOT NULL, location VARCHAR(200), sort_order INT DEFAULT 0,
    status VARCHAR(32) DEFAULT 'ENABLED', remark VARCHAR(500)
);
CREATE TABLE shift_period (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, code VARCHAR(32) NOT NULL, name VARCHAR(100) NOT NULL,
    start_time TIME NOT NULL, end_time TIME NOT NULL, cross_day TINYINT DEFAULT 0, sort_order INT DEFAULT 0,
    status VARCHAR(32) DEFAULT 'ENABLED', remark VARCHAR(500)
);
CREATE TABLE week_plan (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, department_id BIGINT NOT NULL, week_code VARCHAR(16) NOT NULL,
    start_date DATE NOT NULL, end_date DATE NOT NULL, source_type VARCHAR(32) DEFAULT 'MANUAL', rule_id BIGINT,
    rule_version INT, import_record_id BIGINT, status VARCHAR(32) DEFAULT 'DRAFT', published_at TIMESTAMP(3),
    published_by BIGINT, cancelled_at TIMESTAMP(3), cancelled_by BIGINT, cancel_reason VARCHAR(500),
    created_by BIGINT NOT NULL, version INT DEFAULT 0, revision INT DEFAULT 1
);
CREATE TABLE schedule (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, week_plan_id BIGINT NOT NULL, doctor_id BIGINT NOT NULL,
    department_id BIGINT NOT NULL, room_id BIGINT NOT NULL, shift_period_id BIGINT NOT NULL,
    work_date DATE NOT NULL, start_time TIMESTAMP(3) NOT NULL, end_time TIMESTAMP(3) NOT NULL,
    slot_duration_minutes INT DEFAULT 15, capacity_per_slot INT DEFAULT 1, registration_level_id BIGINT NOT NULL,
    registration_level_name VARCHAR(50) NOT NULL, registration_fee DECIMAL(10,2) NOT NULL,
    status VARCHAR(32) DEFAULT 'DRAFT', remark VARCHAR(500), created_by BIGINT NOT NULL, version INT DEFAULT 0
);
CREATE TABLE schedule_slot (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, schedule_id BIGINT NOT NULL,
    start_time TIMESTAMP(3) NOT NULL, end_time TIMESTAMP(3) NOT NULL, capacity INT NOT NULL,
    booked_count INT DEFAULT 0, held_count INT DEFAULT 0, status VARCHAR(32) DEFAULT 'OPEN', version INT DEFAULT 0
);
CREATE TABLE payment_order (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, pay_order_no VARCHAR(32) NOT NULL,
    biz_type VARCHAR(32) NOT NULL, biz_order_no VARCHAR(64) NOT NULL, user_id BIGINT NOT NULL,
    patient_id BIGINT NOT NULL, title VARCHAR(255) NOT NULL, amount DECIMAL(12,2) NOT NULL,
    paid_amount DECIMAL(12,2) DEFAULT 0, refunded_amount DECIMAL(12,2) DEFAULT 0,
    status VARCHAR(32) DEFAULT 'PENDING_PAYMENT', paid_at TIMESTAMP(3), closed_at TIMESTAMP(3), version INT DEFAULT 0,
    UNIQUE(biz_type, biz_order_no)
);
CREATE TABLE payment_order_item (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, order_id BIGINT NOT NULL,
    item_type VARCHAR(32) NOT NULL, item_name VARCHAR(128) NOT NULL, unit_price DECIMAL(12,2) NOT NULL,
    quantity DECIMAL(12,3) NOT NULL, amount DECIMAL(12,2) NOT NULL, source_id BIGINT NOT NULL,
    UNIQUE(order_id, source_id)
);
CREATE TABLE payment_transaction (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, transaction_no VARCHAR(32) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL UNIQUE, channel VARCHAR(32) NOT NULL DEFAULT 'MOCK',
    amount DECIMAL(12,2) NOT NULL, status VARCHAR(32) NOT NULL DEFAULT 'SUCCESS', paid_at TIMESTAMP(3) NOT NULL
);
CREATE TABLE refund_record (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, refund_no VARCHAR(32) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL UNIQUE, transaction_id BIGINT NOT NULL UNIQUE, refund_amount DECIMAL(12,2) NOT NULL,
    reason_code VARCHAR(32) NOT NULL, reason_desc VARCHAR(255), status VARCHAR(32) NOT NULL DEFAULT 'SUCCESS',
    applied_by BIGINT NOT NULL, refunded_at TIMESTAMP(3) NOT NULL
);

INSERT INTO registration_level(id,level_code,registration_level_name,registration_fee) VALUES(301,'NORMAL','普通号',10);
INSERT INTO clinic_room(id,department_id,code,name) VALUES(401,201,'R1','内科一诊室');
INSERT INTO shift_period(id,code,name,start_time,end_time) VALUES(501,'AM','上午','08:00:00','12:00:00');
INSERT INTO week_plan(id,department_id,week_code,start_date,end_date,status,created_by)
VALUES(4001,201,'DEMO',CURRENT_DATE,CURRENT_DATE+7,'PUBLISHED',1001);
INSERT INTO schedule(id,week_plan_id,doctor_id,department_id,room_id,shift_period_id,work_date,start_time,end_time,
                     registration_level_id,registration_level_name,registration_fee,status,created_by)
VALUES(4101,4001,3001,201,401,501,CURRENT_DATE+2,DATEADD('DAY',2,CURRENT_TIMESTAMP),DATEADD('DAY',2,CURRENT_TIMESTAMP)+INTERVAL '1' HOUR,301,'普通号',10,'PUBLISHED',1001);
INSERT INTO schedule_slot(id,schedule_id,start_time,end_time,capacity)
SELECT 5001,id,start_time,end_time,6 FROM schedule WHERE id=4101;
