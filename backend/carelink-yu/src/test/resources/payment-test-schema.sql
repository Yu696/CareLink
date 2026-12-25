-- H2 test schema for payment tests. MySQL deployments use Flyway V2 and V10.
CREATE TABLE IF NOT EXISTS patient (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    patient_no VARCHAR(32),
    patient_name VARCHAR(50),
    gender VARCHAR(16) DEFAULT 'UNKNOWN',
    birth_date DATE,
    id_card VARCHAR(512),
    phone VARCHAR(20),
    address VARCHAR(255),
    emergency_contact VARCHAR(50),
    emergency_phone VARCHAR(20),
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    deleted TINYINT NOT NULL DEFAULT 0,
    insurance_type VARCHAR(24)
);

CREATE TABLE IF NOT EXISTS user_patient_relation (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    user_id BIGINT NOT NULL,
    patient_id BIGINT NOT NULL,
    relation_type VARCHAR(16) NOT NULL DEFAULT 'SELF',
    is_default TINYINT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    verified_at TIMESTAMP(3),
    verified_by BIGINT,
    UNIQUE (user_id, patient_id)
);

CREATE TABLE IF NOT EXISTS payment_order (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    pay_order_no VARCHAR(32) NOT NULL UNIQUE,
    biz_type VARCHAR(32) NOT NULL,
    biz_order_no VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    patient_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    paid_amount DECIMAL(12,2) NOT NULL DEFAULT 0,
    refunded_amount DECIMAL(12,2) NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING_PAYMENT',
    paid_at TIMESTAMP(3),
    closed_at TIMESTAMP(3),
    version INT NOT NULL DEFAULT 0,
    UNIQUE (biz_type, biz_order_no)
);

CREATE TABLE IF NOT EXISTS payment_order_item (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    order_id BIGINT NOT NULL,
    item_type VARCHAR(32) NOT NULL,
    item_name VARCHAR(128) NOT NULL,
    unit_price DECIMAL(12,2) NOT NULL,
    quantity DECIMAL(12,3) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    source_id BIGINT NOT NULL,
    UNIQUE (order_id, source_id)
);

CREATE TABLE IF NOT EXISTS payment_transaction (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    transaction_no VARCHAR(32) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL UNIQUE,
    channel VARCHAR(32) NOT NULL DEFAULT 'MOCK',
    amount DECIMAL(12,2) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'SUCCESS',
    paid_at TIMESTAMP(3) NOT NULL
);

CREATE TABLE IF NOT EXISTS refund_record (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    refund_no VARCHAR(32) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL UNIQUE,
    transaction_id BIGINT NOT NULL UNIQUE,
    refund_amount DECIMAL(12,2) NOT NULL,
    reason_code VARCHAR(32) NOT NULL,
    reason_desc VARCHAR(255),
    status VARCHAR(32) NOT NULL DEFAULT 'SUCCESS',
    applied_by BIGINT NOT NULL,
    refunded_at TIMESTAMP(3) NOT NULL
);
