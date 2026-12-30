-- CareLink 余组 · 缴费单、费用明细、模拟支付流水、模拟退款记录。主键由应用生成，时间点使用 UTC。

CREATE TABLE `payment_order` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `pay_order_no` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '缴费单号',
    `biz_type` VARCHAR(32) NOT NULL COMMENT 'REGISTRATION、INPATIENT_SETTLEMENT、EXAM_ORDER、PRESCRIPTION。INPATIENT_PREPAY 预留',
    `biz_order_no` VARCHAR(64) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '挂号 orderNo，住院 batchNo，检查 examOrderNo，药费 prescriptionNo',
    `user_id` BIGINT NOT NULL COMMENT '获授权付款账号，不能填接诊医务人员账号',
    `patient_id` BIGINT NOT NULL COMMENT '就诊人',
    `title` VARCHAR(255) NOT NULL COMMENT '费用标题',
    `amount` DECIMAL(12,2) NOT NULL COMMENT '应付金额，等于明细合计',
    `paid_amount` DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT '初始 0，支付成功后等于应付',
    `refunded_amount` DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT '初始 0，全额退款后等于实付',
    `status` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'PENDING_PAYMENT' COMMENT 'PENDING_PAYMENT、PAID、CLOSED、REFUNDED',
    `paid_at` DATETIME(3) NULL COMMENT '支付时间',
    `closed_at` DATETIME(3) NULL COMMENT '未支付业务撤销时间',
    `version` INT NOT NULL DEFAULT 0 COMMENT '状态并发校验',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_pay_order_no (`pay_order_no`),
    UNIQUE KEY uq_biz_type_biz_order_no (`biz_type`, `biz_order_no`),
    KEY ix_user_id_create_time (`user_id`, `create_time`),
    CONSTRAINT ck_payment_order_01 CHECK (`status` IN ('PENDING_PAYMENT', 'PAID', 'CLOSED', 'REFUNDED')),
    CONSTRAINT ck_payment_order_02 CHECK (amount > 0),
    CONSTRAINT ck_payment_order_03 CHECK ((status IN ('PENDING_PAYMENT','CLOSED') AND paid_amount = 0 AND refunded_amount = 0) OR (status = 'PAID' AND paid_amount = amount AND refunded_amount = 0) OR (status = 'REFUNDED' AND refunded_amount = paid_amount AND paid_amount = amount))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='缴费单';

CREATE TABLE `payment_order_item` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `order_id` BIGINT NOT NULL COMMENT '缴费单主键',
    `item_type` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL COMMENT 'REGISTRATION_FEE、BED_FEE、CARE_FEE、TREATMENT_FEE、OTHER、EXAM_FEE、LAB_FEE、DRUG_FEE',
    `item_name` VARCHAR(128) NOT NULL COMMENT '原业务费用名快照',
    `unit_price` DECIMAL(12,2) NOT NULL COMMENT '原业务已确认单价',
    `quantity` DECIMAL(12,3) NOT NULL COMMENT '正数，最多三位小数',
    `amount` DECIMAL(12,2) NOT NULL COMMENT '按行四舍五入至分，后端核对合计',
    `source_id` BIGINT NOT NULL COMMENT '同业务来源行 ID，挂号为 registrationLevelId，住院为 chargeId，检查为 examRequestId，药费为 prescriptionItemId',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_order_id_source_id (`order_id`, `source_id`),
    CONSTRAINT ck_payment_order_item_01 CHECK (`item_type` IN ('REGISTRATION_FEE', 'BED_FEE', 'CARE_FEE', 'TREATMENT_FEE', 'OTHER', 'EXAM_FEE', 'LAB_FEE', 'DRUG_FEE')),
    CONSTRAINT ck_payment_order_item_02 CHECK (quantity > 0 AND unit_price >= 0 AND amount = ROUND(unit_price * quantity,2))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='费用明细';

CREATE TABLE `payment_transaction` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `transaction_no` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '支付流水号',
    `order_id` BIGINT NOT NULL COMMENT '缴费单主键',
    `channel` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'MOCK' COMMENT 'MOCK',
    `amount` DECIMAL(12,2) NOT NULL COMMENT '取缴费单金额',
    `status` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS、REFUNDED',
    `paid_at` DATETIME(3) NOT NULL COMMENT '成功时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_transaction_no (`transaction_no`),
    UNIQUE KEY uq_order_id (`order_id`),
    CONSTRAINT ck_payment_transaction_01 CHECK (`status` IN ('SUCCESS', 'REFUNDED')),
    CONSTRAINT ck_payment_transaction_02 CHECK (channel = 'MOCK' AND amount > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='模拟支付流水';

CREATE TABLE `refund_record` (
    `id` BIGINT NOT NULL COMMENT '主键，服务端生成',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    `refund_no` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '退款单号',
    `order_id` BIGINT NOT NULL COMMENT '缴费单主键',
    `transaction_id` BIGINT NOT NULL COMMENT '原成功流水主键',
    `refund_amount` DECIMAL(12,2) NOT NULL COMMENT '等于原实付金额',
    `reason_code` VARCHAR(32) NOT NULL COMMENT 'REG_CANCEL、RESCHEDULE、SUSPENSION、INPATIENT_CANCEL、EXAM_CANCEL、PRESCRIPTION_CANCEL、OUT_OF_STOCK',
    `reason_desc` VARCHAR(255) NULL COMMENT '操作原因',
    `status` VARCHAR(32) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS，同事务提交后可见',
    `applied_by` BIGINT NOT NULL COMMENT '经授权的业务发起账号',
    `refunded_at` DATETIME(3) NOT NULL COMMENT '模拟退款完成时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY uq_refund_no (`refund_no`),
    UNIQUE KEY uq_order_id (`order_id`),
    UNIQUE KEY uq_transaction_id (`transaction_id`),
    CONSTRAINT ck_refund_record_01 CHECK (status = 'SUCCESS' AND refund_amount > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='模拟退款记录';
