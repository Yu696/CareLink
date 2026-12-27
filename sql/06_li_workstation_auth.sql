-- 新增功能端工作站账号与会话表（只新增表，不修改已有表；可重复执行）。
-- 适用：已有数据、已部署的 carelink_li 数据库。执行前先备份；不要执行 01 初始化脚本。
-- 职工账号只能由 ADMIN 创建（POST /api/li/v1/admin/site-accounts），不存在公开的职工自助注册。
-- 首次部署没有管理员时，用环境变量 CARELINK_SITE_ADMIN_USERNAME / CARELINK_SITE_ADMIN_PASSWORD
-- 启动应用创建首个 ADMIN（已有同名账号不会覆盖密码）。
-- 如果之前执行过允许自助注册的旧版 06，请先执行 07_li_workstation_auth_roles.sql 重建账号表。

CREATE DATABASE IF NOT EXISTS carelink_li
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE carelink_li;

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS site_account (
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='功能端工作站账号';

CREATE TABLE IF NOT EXISTS site_account_session (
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
