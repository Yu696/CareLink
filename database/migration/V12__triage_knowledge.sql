-- 不随迁移导入演示知识或排班。科室关联可在院内目录初始化后维护。
CREATE TABLE disease_knowledge (
    id BIGINT PRIMARY KEY,
    disease_name VARCHAR(100) NOT NULL UNIQUE,
    description VARCHAR(500) NOT NULL,
    typical_symptoms VARCHAR(500) NOT NULL,
    associated_symptoms VARCHAR(500),
    keywords VARCHAR(500) NOT NULL,
    risk_signs VARCHAR(500),
    followup_questions VARCHAR(500),
    source VARCHAR(500) NOT NULL,
    review_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    status VARCHAR(16) NOT NULL DEFAULT 'DISABLED',
    CHECK (review_status IN ('PENDING','DEMO','APPROVED','REJECTED')),
    CHECK (status IN ('ENABLED','DISABLED'))
);
CREATE TABLE disease_department (
    id BIGINT PRIMARY KEY,
    disease_id BIGINT NOT NULL,
    department_id BIGINT NOT NULL,
    priority INT NOT NULL DEFAULT 1,
    recommendation_reason VARCHAR(300) NOT NULL,
    UNIQUE (disease_id,department_id),
    FOREIGN KEY (disease_id) REFERENCES disease_knowledge(id),
    FOREIGN KEY (department_id) REFERENCES department(id),
    CHECK (priority>0)
);
ALTER TABLE triage_result ADD COLUMN direction_snapshot TEXT;
