-- CareLink 李组 · 药房单药补货流水表
-- 用途：记录单药补货前后库存、操作药师、批号/有效期和备注；不涉及采购、供应商或付款。
-- 可重复执行：CREATE TABLE IF NOT EXISTS；不 DROP、不清空、不修改已有药品及库存数据。
-- 已有部署库备份后执行本脚本即可；空库初始化仍使用 01（开发库）或 04（部署库）。

USE carelink_li;

CREATE TABLE IF NOT EXISTS drug_stock_in (
  id                  BIGINT         NOT NULL COMMENT '主键，服务端 ASSIGN_ID 生成',
  drug_id             BIGINT         NOT NULL COMMENT '药品',
  drug_code           VARCHAR(64)    NOT NULL COMMENT '补货时药品编码快照',
  drug_name           VARCHAR(128)   NOT NULL COMMENT '补货时药品名称快照',
  quantity            DECIMAL(12,3)  NOT NULL COMMENT '本次补货数量',
  stock_before        DECIMAL(12,3)  NOT NULL COMMENT '补货前库存',
  stock_after         DECIMAL(12,3)  NOT NULL COMMENT '补货后库存',
  batch_no            VARCHAR(64)    NULL COMMENT '批号',
  expiry_date         DATE           NULL COMMENT '有效期至',
  remark              VARCHAR(255)   NULL COMMENT '补货备注',
  operator_doctor_id  BIGINT         NOT NULL COMMENT '操作药师 doctorId（余组）',
  operator_name       VARCHAR(128)   NOT NULL COMMENT '操作药师姓名快照',
  created_at          DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_drug_stock_in_drug_time (drug_id, created_at),
  KEY idx_drug_stock_in_time (created_at),
  CONSTRAINT fk_drug_stock_in_drug FOREIGN KEY (drug_id) REFERENCES drug_info (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='药房单药补货流水';
