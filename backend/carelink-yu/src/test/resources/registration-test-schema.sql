-- H2 (MODE=MySQL) schema for registration/patient/notification integration tests.
CREATE TABLE sys_user (
    id BIGINT PRIMARY KEY, username VARCHAR(64) NOT NULL UNIQUE, password VARCHAR(255) NOT NULL,
    real_name VARCHAR(100), phone VARCHAR(20), avatar BIGINT, status VARCHAR(16) DEFAULT 'ENABLED',
    last_login_time TIMESTAMP(3), deleted TINYINT DEFAULT 0,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE sys_role (
    id BIGINT PRIMARY KEY, role_code VARCHAR(32) UNIQUE, role_name VARCHAR(50), description VARCHAR(255),
    status VARCHAR(16) DEFAULT 'ENABLED',
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE sys_user_role (
    id BIGINT PRIMARY KEY, user_id BIGINT, role_id BIGINT, UNIQUE(user_id, role_id),
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE patient (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, patient_no VARCHAR(32) NOT NULL,
    patient_name VARCHAR(50) NOT NULL, gender VARCHAR(16) NOT NULL, birth_date DATE,
    id_card VARCHAR(512), phone VARCHAR(20), address VARCHAR(255), emergency_contact VARCHAR(50),
    emergency_phone VARCHAR(20), status VARCHAR(16) DEFAULT 'ENABLED', deleted TINYINT DEFAULT 0,
    insurance_type VARCHAR(24)
);
CREATE TABLE user_patient_relation (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP, user_id BIGINT NOT NULL, patient_id BIGINT NOT NULL,
    relation_type VARCHAR(16) NOT NULL, is_default TINYINT DEFAULT 0, status VARCHAR(16) DEFAULT 'PENDING',
    verified_at TIMESTAMP(3), verified_by BIGINT, UNIQUE(user_id, patient_id)
);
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
CREATE TABLE department (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, department_code VARCHAR(32) NOT NULL,
    department_name VARCHAR(100) NOT NULL, parent_id BIGINT, description VARCHAR(2000),
    service_scope VARCHAR(2000), keywords VARCHAR(2000), location VARCHAR(200), phone VARCHAR(20),
    sort_order INT DEFAULT 0, status VARCHAR(16) DEFAULT 'ENABLED', deleted TINYINT DEFAULT 0
);
CREATE TABLE doctor (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, user_id BIGINT NOT NULL, employee_no VARCHAR(32) NOT NULL,
    gender VARCHAR(16) NOT NULL, title VARCHAR(50), specialty VARCHAR(2000), specialty_tags VARCHAR(2000),
    introduction VARCHAR(2000), status VARCHAR(16) DEFAULT 'ACTIVE', deleted TINYINT DEFAULT 0
);
CREATE TABLE doctor_department (
    id BIGINT PRIMARY KEY, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, doctor_id BIGINT NOT NULL, department_id BIGINT NOT NULL,
    is_primary TINYINT DEFAULT 0, outpatient_enabled TINYINT DEFAULT 0, status VARCHAR(16) DEFAULT 'ENABLED'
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
