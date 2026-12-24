# 相对 develop 实体类修改说明

> 对照基线：`CareLink-develop/docs/三组联合设计/01_三组总体实体类与字段.md` 李组 L1～L13  
> 修改目的：落实本组精细化要求；仪器在岗字段因接口对齐保持联合设计的 `OnDuty`  
> 未改 develop 仓库中的联合文档；本文说明本组实现相对该基线的差异

---

## 1. 修改原则

1. develop 已规定的李组表名、主责边界、跨组 ID 全部保留。
2. 联合接口已经返回或接收的字段不改名、不改类型。
3. 本组只补充执行所需列，不把沈组、余组主责表搬回李组库。
4. 第二组精细化稿与联合设计冲突时，以联合设计为准。
5. 仪器在岗字段保持 `OnDuty`，并对外暴露状态接口；维修继续使用 `equipState=MAINTENANCE`。
6. 主键按公共技术栈由服务端 `ASSIGN_ID` 生成，DDL 不使用 `AUTO_INCREMENT`。

---

## 2. 必须向其他组说明的变更

### 2.1 检查检验仪器：保持 OnDuty

develop 原稿 `MedicalEquipment`：

| 属性 | 列 | 含义 |
| --- | --- | --- |
| equipState | equip_state | IDLE / BUSY / MAINTENANCE |
| onDuty | on_duty | 是否在岗 |

本组实现与联合设计一致：

| 属性 | 列 | 含义 |
| --- | --- | --- |
| equipState | equip_state | 保持不变，表示运行占用；维修为 `MAINTENANCE` |
| onDuty | on_duty | 是否在岗 |

曾将 `onDuty` 改为三态 `state`。因跨组接口仍读取 `onDuty`，已改回布尔值。

分诊过滤：`enabled=1` 且 `on_duty=1` 且 `equip_state!=MAINTENANCE`。  
`equipState` 继续用于空闲 / 忙碌 / 维修统计。

### 2.2 新增仪器状态接口

develop 接口清单没有仪器状态查询。本组新增并暴露：

实体接口：

- `EquipmentStateView`：`getOnDuty()` / `setOnDuty()` / `isAssignable()`
- `MedicalEquipment` 实现该接口

HTTP 接口：

| 暴露范围 | 方法 | 路径 |
| --- | --- | --- |
| 本组工作站 | GET | `/api/li/v1/medical-equipments` |
| 本组工作站 | GET | `/api/li/v1/medical-equipments/{equipmentId}` |
| 本组工作站 | GET | `/api/li/v1/medical-equipments/{equipmentId}/state` |
| 本组工作站 | PUT | `/api/li/v1/medical-equipments/{equipmentId}/state` |
| 内部只读 | GET | `/internal/li/v1/medical-equipments` |
| 内部只读 | GET | `/internal/li/v1/medical-equipments/{equipmentId}/state` |
| 内部只读 | GET | `/internal/li/v1/medical-equipments/assignable` |

返回包含 `onDuty`、`equipState`、`assignable`、`waitingCount`。  
内部接口只读；改在岗只允许本组工作站。

对沈组、余组的现有路径没有替换。LI-WS-02 分诊继续读取仪器 `onDuty` 与 `equipState`。

---

## 3. 逐实体修改

### L1 ExamDoctor

- 保留 develop 全部 5 个字段，`onDuty` 不改。人员在岗仍按联合接口校验。
- 增补 `createdAt`、`updatedAt`。

### L2 Pharmacist

- 保留 develop 全部 4 个字段，`onDuty` 不改。
- 增补时间戳。
- 继续约定：对外 `pharmacistId` = `doctorId`，不是本地主键。

### L3 MedicalTechnology

- 保留 develop 7 个字段，LI-CAT 返回集合不变。
- 按第二组精细化要求增补 `techCode`、`techFormat`、`priceType`、时间戳。
- `techCode` 建唯一索引，便于目录维护。

### L4 MedicalEquipment

保留联合字段：

- `onDuty` / `on_duty`
- `equipState`、`dutyDoctorId`、`departmentId`、`equipName`、`equipType`

新增：

- `equipCode`、`serviceZone`、`location`、`enabled`、时间戳

实体行为：

- 实现 `EquipmentStateView`
- 可分配条件：启用、`onDuty=true`、`equipState` 不是 `MAINTENANCE`

### L5 TechEquipmentRel

- 字段与唯一约束保持 develop 原样。
- 增补时间戳。
- 分诊仍先按本表做适症匹配，再按仪器 `onDuty` 与 `equipState` 过滤。

### L6 ExamExecution

develop 15 个字段全部保留。为接住 LI-EXAM-01 请求体和 LI-EXAM-05 撤销，增补：

- `examOrderNo`、`orderingDoctorId`
- `itemName`、`itemPrice`、`quantity`
- `payOrderNo`、`payStatus`
- `cancelled`、`cancelReason`、`cancelledAt`
- 时间戳

这些列是本组执行底账。回写沈组时仍只提交 SH-EXAM-05 规定的执行字段。

### L7 ExamQueue

develop 5 个字段保留。增补挂号、患者、检查类型、签到时间、叫号时间、叫号医生、完成时间。  
`equipmentId` 仍允许分诊前为空。

### L8 AiDiagnosisAdvice

- develop 9 个字段保留。
- 增补 `updatedAt`。
- `examOrderId` 唯一，避免同一总单多条当前建议。

### L9 PharmacyQueue

develop 6 个字段保留。增补 `registrationId`、`callTime`、`pharmacistId`、`finishTime`。  
继续以沈组签到时间为排序依据。

### L10 PharmacyReview

develop 字段保留，但可空性调整：

| 字段 | develop | 本组 | 原因 |
| --- | --- | --- | --- |
| pharmacistId | 非空 | 可空 | AI 审方阶段还没有最终药师决定 |
| finalDecision | 非空 | 可空 | 同上 |
| reviewedAt | 非空 | 可空 | 同上 |

增补 `registrationId`、`patientId`、`allergyStatus`。  
业务规则不变：AI 意见不能直接改处方状态，最终以药师 `finalDecision` 为准。

### L11 PharmacyDispense

- develop 6 个字段保留，`prescriptionNo` 唯一。
- 增补 `registrationId`、`patientId`、`payStatus`。
- 另增 `pharmacy_dispense_item`，记录每条 `prescriptionItemId` 的扣减前后库存，防止重复发药时再次减库存。

### L12 DrugInfo

- develop 7 个字段保留。
- 明确不增加预扣列，继续以 `stockQuantity` 为当前真实库存。
- 按目录维护需要增补 `drugCode`、`drugUnit`、`manufacturer`、`stockWarning`、`usageNotice`。
- LI-DRUG-02 返回字段不变。

### L13 AiInvokeLog

- develop 7 个字段保留，`scene` 仍为 `ASSIGN` / `DIAGNOSIS` / `PHARMACY_REVIEW`。
- 增补 `requestId`、`registrationId`、`patientId`、`errorMessage`，便于对照公共 AI 调用。

---

## 4. develop 未列、本组新增的表

这些表不改变三组主责划分，只服务李组内部接口。

| 表 | 原因 |
| --- | --- |
| drug_interaction | LI-DRUG-04 需要相互作用知识；知识不足必须返回 unchecked，不能假装无相互作用 |
| pharmacy_dispense_item | 发药按处方行扣库存，并留下对账明细 |
| idempotency_record | 联合约定写接口传 Idempotency-Key，长度 1～64 |

develop 统计李组 13 张业务表。本组实现以这 13 张为基线，另加 3 张内部表。若后续要把内部表计入全项目表数量，需要三组一起改统计口径。

---

## 5. 明确不按 develop 以外旧稿恢复的内容

下列内容出现在第二组精细化稿中，但与 develop 联合设计冲突，本组实体不恢复：

1. 李组建 `exam_order` / `exam_request` 申请主表，并自己生成 `examRequestId`。
2. 李组保存正式处方、处方头和开方预扣。
3. 李组自建患者、挂号、缴费、签到、过敏史、病历主表。
4. 李组自建带登录密码的 `doctor`、`department` 主档。
5. 主键使用 INT，关联键使用 `register_id`、`payment_id`、`deptment_id`。

李组通过只读 DTO 读取这些跨组对象：`ExamCheckInView`、`PharmacyCheckInView`、`PrescriptionView`、`AllergyView`。

---

## 6. 对 develop 文档的影响

本次修改发生在李组实现层，develop 目录中的联合文档尚未改写。若后续要把实现同步回 develop，建议至少更新：

1. `01_三组总体实体类与字段.md` 的 L4：保持 `onDuty`，可补充状态接口所需展示字段。
2. `02_三组接口文档集合.md`、`07_沈李门诊检查处方与药房.md`：增加仪器状态查询与更新接口。
3. 分诊说明：继续按 `onDuty=0` 或 `equipState=MAINTENANCE` 过滤。
4. 如采纳 `PharmacyReview` 可空调整，同步修改 L10 的非空标记。

联调以联合设计的 `onDuty` 为准。本组状态接口返回 `onDuty` 与 `equipState`。

---

## 7. 兼容与迁移

空开发库直接执行仓库根目录的 `sql/01_li_schema.sql`。该脚本含 `DROP TABLE`，已有数据的库改用 `sql/04_li_schema_deploy.sql`。

主键已按公共技术栈改为服务端 `ASSIGN_ID`，DDL 不再使用 `AUTO_INCREMENT`。若库是按旧版脚本建出、主键仍自增，执行 `sql/05_li_migrate_drop_auto_increment.sql`。该脚本会临时关闭外键检查，避免 ERROR 1833，结束后恢复；已有主键值保持不变。

若已经按上一版脚本建出 `medical_equipment.state`：

1. 执行仓库根目录的 `sql/03_li_migrate_equipment_state.sql`
2. `state=AVAILABLE` 转为 `on_duty=1`
3. 其余转为 `on_duty=0`
4. `state=MAINTENANCE` 时同步 `equip_state=MAINTENANCE`
5. 删除 `state` 列

---

## 8. 修改摘要

| 项目 | develop 基线 | 本组实现 |
| --- | --- | --- |
| 李组主责表 | 13 张 | 13 张全部保留 |
| 仪器在岗字段 | onDuty 布尔 | 保持 onDuty，并暴露状态接口 |
| 仪器运行状态 | equipState | 保留 |
| 人员在岗字段 | exam_doctor / pharmacist.onDuty | 保留 |
| 库存 | 不预扣 | 不预扣 |
| 跨组主数据 | 沈组 / 余组 | 只读引用 |
| 内部增补表 | 无 | 相互作用、发药明细、幂等记录 |
| 主键生成 | 服务端生成 BIGINT | MyBatis-Plus ASSIGN_ID，无 AUTO_INCREMENT |
