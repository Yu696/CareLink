-- 将旧版“允许职工自助注册”的工作站账号表升级为“管理员创建 + 角色”结构。
-- 仅当已执行过旧版 06（site_account 没有 role_code 列）时执行；全新库直接执行新版 06 即可。
--
-- 重要：旧版账号是员工自报一个在岗 doctorId 自助注册的，无法证明账号与本人档案的绑定关系，
-- 不能直接赋予 PHARMACIST / EXAM_DOCTOR 角色，因此本迁移会清空旧账号和旧会话。
-- 执行前先备份；执行后由管理员重新创建职工账号，并设置 CARELINK_SITE_ADMIN_USERNAME /
-- CARELINK_SITE_ADMIN_PASSWORD 启动应用创建首个 ADMIN，或先恢复已有管理员账号。

USE carelink_li;

SET NAMES utf8mb4;

-- 旧会话 -> 旧账号都要重建，避免把不可信的“自助注册绑定”延续成正式角色账号。
DROP TABLE IF EXISTS site_account_session;
DROP TABLE IF EXISTS site_account;

CREATE TABLE site_account (
  id                 BIGINT        NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  site               VARCHAR(16)   NOT NULL COMMENT 'PHARMACY 药房发药系统 / EXAM 检查检验系统',
  username           VARCHAR(32)   NOT NULL COMMENT '登录名',
  password_hash      VARCHAR(255)  NOT NULL COMMENT 'PBKDF2 密码摘要，不保存明文',
  display_name       VARCHAR(64)   NOT NULL COMMENT '显示名称',
  role_code          VARCHAR(16)   NOT NULL COMMENT 'ADMIN / PHARMACIST / EXAM_DOCTOR',
  doctor_id          BIGINT        NULL COMMENT '由管理员绑定的本组医生/药师业务 ID；ADMIN 为空',
  department_id      BIGINT        NULL COMMENT '绑定人员所属科室；ADMIN 为空',
  enabled            TINYINT(1)    NOT NULL DEFAULT 1 COMMENT '是否允许登录',
  created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_site_account_username (site, username),
  KEY idx_site_account_doctor (site, doctor_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='功能端工作站账号（管理员创建，含角色）';

CREATE TABLE site_account_session (
  id                 BIGINT        NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  token_hash         CHAR(64)      NOT NULL COMMENT '随机会话令牌的 SHA-256 摘要',
  account_id         BIGINT        NOT NULL COMMENT 'site_account.id',
  site               VARCHAR(16)   NOT NULL COMMENT 'PHARMACY / EXAM',
  expires_at         DATETIME(3)   NOT NULL COMMENT '会话过期时间 UTC',
  created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_site_account_session_token (token_hash),
  KEY idx_site_account_session_account (account_id),
  KEY idx_site_account_session_expiry (expires_at),
  CONSTRAINT fk_site_account_session_account FOREIGN KEY (account_id) REFERENCES site_account (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='功能端工作站会话';
