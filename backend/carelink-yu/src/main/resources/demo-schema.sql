-- Only the three identity tables. MySQL deployments use Flyway V1..V11.
CREATE TABLE sys_user (
    id BIGINT PRIMARY KEY, username VARCHAR(64) NOT NULL UNIQUE, password VARCHAR(255) NOT NULL,
    real_name VARCHAR(100), phone VARCHAR(20), avatar BIGINT, status VARCHAR(16) DEFAULT 'ENABLED',
    last_login_time TIMESTAMP(3), deleted BOOLEAN DEFAULT FALSE,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE sys_role (
    id BIGINT PRIMARY KEY, role_code VARCHAR(32) UNIQUE, role_name VARCHAR(50), description VARCHAR(255),
    status VARCHAR(16) DEFAULT 'ENABLED',
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE sys_user_role (
    id BIGINT PRIMARY KEY, user_id BIGINT, role_id BIGINT, UNIQUE(user_id,role_id),
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
