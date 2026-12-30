-- H2 test schema for medicalstaff tests. MySQL deployments use Flyway V3..V11.
CREATE TABLE IF NOT EXISTS department (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    department_code VARCHAR(32) NOT NULL UNIQUE,
    department_name VARCHAR(100) NOT NULL,
    parent_id BIGINT,
    description CLOB,
    service_scope CLOB,
    keywords VARCHAR(1000) NOT NULL DEFAULT '[]',
    location VARCHAR(200),
    phone VARCHAR(20),
    sort_order INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    deleted TINYINT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS doctor (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    user_id BIGINT NOT NULL UNIQUE,
    employee_no VARCHAR(32) NOT NULL UNIQUE,
    gender VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    title VARCHAR(50),
    specialty CLOB,
    specialty_tags VARCHAR(1000) NOT NULL DEFAULT '[]',
    introduction CLOB,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    deleted TINYINT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS doctor_department (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    doctor_id BIGINT NOT NULL,
    department_id BIGINT NOT NULL,
    is_primary TINYINT NOT NULL DEFAULT 0,
    outpatient_enabled TINYINT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    UNIQUE (doctor_id, department_id)
);

CREATE TABLE IF NOT EXISTS nurse (
    id BIGINT PRIMARY KEY,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    user_id BIGINT NOT NULL UNIQUE,
    employee_no VARCHAR(32) NOT NULL UNIQUE,
    department_id BIGINT NOT NULL,
    nurse_type VARCHAR(16) NOT NULL,
    gender VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    title VARCHAR(50),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    deleted TINYINT NOT NULL DEFAULT 0
);
