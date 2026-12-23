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
