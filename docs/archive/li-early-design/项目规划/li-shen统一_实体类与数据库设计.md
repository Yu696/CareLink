# 李组 × 沈组统一设计 — 实体类与数据库

> **文档版本**：v1.0  
> **日期**：2026-12-21  
> **适用范围**：李组（检查检验执行 + 药房）与沈组（门诊申请、处方、签到、病历）的门诊后半段。住院域仍以沈组 T4-3 既有 40 张表为准，本文不重写住院表。  
> **依据**：双方 2026-12-21 已确认口径。旧稿中与本文冲突的字段、表归属，一律以本文为准。

---

## 1. 已确认口径

| 事项 | 归属与规范 |
| --- | --- |
| 检查申请 `ExamOrder` / `ExamRequest` | 沈组建表、建单、维护申请主键 |
| 检查检验项目字段 | 李组规范：`medicalTechnologyId`、`CHECK`/`INSPECTION`、`requestInfo`、业务状态 `OPENED`/`PENDING_PAY` 等 |
| 项目字典 `MedicalTechnology`、仪器、库存 | 李组 |
| 处方主数据 | 沈组维护 |
| 药物明细字段 | 李组规范：`drugId`、`drugName`、`drugUsage`、`drugNumber`、`drugPrice` |
| 药房过程、药房状态、缺药打回、扣库存 | 李组逻辑 |
| 缴费单、支付状态 | 统一调用余组；字段用 `payOrderNo`、`payStatus` |
| 签到 | 沈组提供；李组入队前查询 |
| 病历、过敏史 | 沈组开发并开放只读接口 |
| 检查医生、药师 | 按第一组 `Doctor.doctorId`，不使用 `userId`/`staffId` 作为业务主键 |
| 开方后 | 沈组归档病历 |
| 药房同意后 | 李组调余组创建缴费单 → 患者缴费 → 李组发药并扣库存；已归档病历不改 |
| 药房不同意或缺药 | 驳回/打回门诊医生重新开方 |

跨组不建物理外键，只保存对方 ID 和必要快照。每张表只有一个写入方。

---

## 2. 统一数据约定

| 项 | 约定 |
| --- | --- |
| 数据库 | MySQL 8，`utf8mb4` |
| 主键 | `BIGINT`，服务生成；接口中的 ID 一律字符串 |
| 字段（库） | 小写 + 下划线 |
| 字段（Java / JSON） | 小驼峰 |
| 时间 | 库内 UTC；接口 ISO 8601，带偏移 |
| 金额 | 元，`DECIMAL(12,2)` |
| 数量 | 药品数量 `DECIMAL(12,3)` |
| 逻辑删除 | 不做跨组物理删除；取消用状态 |

支付状态只使用余组口径：

`PENDING_PAYMENT` / `PAID` / `CLOSED` / `REFUNDED`

检查业务状态与支付状态分开存放，禁止再用 `UNPAID` 或把 `PENDING_PAY` 当成支付状态。

---

## 3. 表清单与写入方

### 3.1 沈组主责

| 序号 | 实体类 | 表名 | 用途 |
| --- | --- | --- | --- |
| S1 | ExamOrder | `exam_order` | 一次门诊检查/检验申请总单 |
| S2 | ExamRequest | `exam_request` | 单个检查/检验项目 |
| S3 | ExamCheckIn | `exam_check_in` | 检查分项签到 |
| S4 | PharmacyCheckIn | `pharmacy_check_in` | 药房取药签到 |
| S5 | Prescription | `prescription` | 门诊处方头 |
| S6 | PrescriptionItem | `prescription_item` | 处方药品明细，字段按李组规范 |
| S7 | EmrRecord 等既有病历表 | 沈组既有表 | 问诊、病历、签名、归档 |
| S8 | PatientAllergyView | 不新建过敏主表 | 沈组对李组开放过敏史只读接口；主数据仍可由沈组汇聚后提供 |

沈组不再用 `inpatient_order` / `order_item` 作为门诊检查申请和处方明细的对外主数据。门诊检查走 `exam_order` / `exam_request`；处方明细走 `prescription_item`。

### 3.2 李组主责

| 序号 | 实体类 | 表名 | 用途 |
| --- | --- | --- | --- |
| L1 | ExamDoctor | `exam_doctor` | 检查检验科医生业务扩展，关联 `doctorId` |
| L2 | Pharmacist | `pharmacist` | 药师业务扩展，关联 `doctorId` |
| L3 | MedicalTechnology | `medical_technology` | 检查检验项目字典 |
| L4 | MedicalEquipment | `medical_equipment` | 仪器 |
| L5 | TechEquipmentRel | `tech_equipment_rel` | 项目与仪器匹配 |
| L6 | ExamExecution | `exam_execution` | 已缴费申请的执行、分诊、结果 |
| L7 | ExamQueue | `exam_queue` | 检查候检队列 |
| L8 | AiDiagnosisAdvice | `ai_diagnosis_advice` | 检查完成后的 AI 诊断 |
| L9 | PharmacyQueue | `pharmacy_queue` | 药房叫号队列 |
| L10 | PharmacyReview | `pharmacy_review` | AI 审方意见与药师最终决定 |
| L11 | PharmacyDispense | `pharmacy_dispense` | 缴费后发药与扣库存记录 |
| L12 | DrugInfo | `drug_info` | 药品与库存 |
| L13 | AiInvokeLog | `ai_invoke_log` | 分诊、诊断、审方 AI 留痕 |

李组不保存正式处方主数据。药房过程通过 `prescriptionNo` 关联沈组处方。

### 3.3 余组主责、两组只引用

| 对象 | 两组用法 |
| --- | --- |
| Doctor | 检查医生、药师、门诊医生都使用 `doctorId` |
| Department | 只存 `departmentId` |
| Patient | 只存 `patientId` |
| Registration | 只存 `registrationId` |
| PaymentOrder | 只存 `payOrderNo`，支付状态以余组查询结果为准 |

---

## 4. 主链路与状态

### 4.1 检查检验

```text
沈组建 exam_order / exam_request（examState=OPENED）
  → 沈组调余组创建检查缴费单（payStatus=PENDING_PAYMENT，examState=PENDING_PAY）
  → 患者缴费，沈组向余组确认 PAID（examState=PAID）
  → 患者按项目到沈组签到
  → 李组查询已签到且已缴费后入检查队列
  → 李组分诊、叫号、执行、上传结果
  → 全部项目完成后，李组生成 AI 诊断，回传沈组/门诊医生
```

`examState`（李组规范，沈组落库）：

| 状态 | 含义 | 谁推进 |
| --- | --- | --- |
| `OPENED` | 已开立，尚未进入待支付 | 沈组 |
| `PENDING_PAY` | 已创建缴费单，等待支付 | 沈组 |
| `PAID` | 余组确认已支付 | 沈组 |
| `CHECKED_IN` | 该项目已在沈组签到 | 沈组 |
| `ASSIGNED` | 已分诊到仪器 | 李组执行后回写沈组 |
| `EXECUTING` | 检查执行中 | 李组执行后回写沈组 |
| `DONE` | 结果已上传 | 李组执行后回写沈组 |
| `CANCELLED` | 申请取消 | 沈组 |

`payStatus` 只表示缴费：`PENDING_PAYMENT` / `PAID` / `CLOSED` / `REFUNDED`。

### 4.2 处方与药房

```text
门诊医生根据检查结果和 AI 诊断开处方
  → 沈组保存 prescription / prescription_item（pharmacyStatus=CONFIRMED）
  → 沈组归档病历
  → 患者到药房，沈组签到
  → 李组确认签到后入药房队列、叫号
  → 李组 AI 处方助手给出意见，药师最终决定
       ├─ 同意：李组调余组创建药费单（WAIT_PAY）
       │     → 患者缴费
       │     → 李组发药、扣库存（DISPENSED）
       │     → 回写沈组；已归档病历不改
       └─ 不同意：不建缴费单、不扣库存，REJECTED 驳回门诊医生重开
  → 缺药：RETURNED，按李组缺药打回逻辑
```

`pharmacyStatus`（李组逻辑，沈组处方头落库，李组通过接口推进）：

| 状态 | 含义 |
| --- | --- |
| `CONFIRMED` | 门诊医生已开方，尚未药房签到 |
| `CHECKED_IN` | 已完成药房签到 |
| `CALLED` | 药师已叫号 |
| `REVIEWED` | 药师已同意处方，尚未建缴费单 |
| `WAIT_PAY` | 已向余组创建药费单，等待缴费 |
| `DISPENSED` | 已缴费、已发药、已扣库存 |
| `REJECTED` | 药师驳回，待门诊医生重开 |
| `RETURNED` | 缺药打回，待门诊医生重开 |
| `CANCELLED` | 处方取消 |

开方、归档、签到、叫号、AI 审方、创建缴费单都不减库存。只有 `payStatus=PAID` 且药师已同意后，李组才发药并扣库存。

---

## 5. 沈组实体明细

### 5.1 ExamOrder — `exam_order`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | `examOrderId` |
| examOrderNo | VARCHAR(32) | 是 | 申请总单号 |
| registrationId | BIGINT | 是 | 余组挂号单 |
| patientId | BIGINT | 是 | 患者 |
| doctorId | BIGINT | 是 | 开单门诊医生 |
| departmentId | BIGINT | 是 | 开单科室 |
| clinicalDiagnosis | VARCHAR(1000) | 否 | 临床诊断 |
| payOrderNo | VARCHAR(32) | 否 | 余组缴费单号 |
| payStatus | VARCHAR(24) | 否 | 余组支付状态 |
| payerUserId | BIGINT | 否 | 付款账号，患者或授权代办 |
| totalAmount | DECIMAL(12,2) | 是 | 总金额快照 |
| itemCount | INT | 是 | 项目数 |
| allDone | TINYINT(1) | 是 | 是否全部完成，默认 0 |
| adviceStatus | VARCHAR(16) | 是 | `NONE` / `READY` / `FAILED` |
| createdAt | DATETIME(3) | 是 | 创建时间 |
| updatedAt | DATETIME(3) | 是 | 更新时间 |
| version | INT | 是 | 乐观锁 |

`U(exam_order_no)`，`I(registration_id)`，`I(pay_order_no)`。

### 5.2 ExamRequest — `exam_request`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | `examRequestId` |
| examOrderId | BIGINT | 是 | 所属总单 |
| medicalTechnologyId | BIGINT | 是 | 李组项目字典 ID |
| examType | VARCHAR(16) | 是 | `CHECK` / `INSPECTION` |
| requestInfo | VARCHAR(500) | 是 | 检查/检验目的 |
| itemName | VARCHAR(128) | 是 | 项目名称快照 |
| itemPrice | DECIMAL(12,2) | 是 | 单价快照 |
| quantity | DECIMAL(12,3) | 是 | 数量，默认 1 |
| examState | VARCHAR(16) | 是 | 见 4.1 |
| checkInStatus | VARCHAR(16) | 是 | `NOT_CHECKED_IN` / `CHECKED_IN` |
| equipmentId | BIGINT | 否 | 李组回写的分诊仪器 |
| assignReason | VARCHAR(500) | 否 | 分诊原因 |
| examResult | TEXT | 否 | 结果正文 |
| resultFileId | BIGINT | 否 | 报告文件 ID |
| finishTime | DATETIME(3) | 否 | 完成时间 |
| createdAt | DATETIME(3) | 是 | 创建时间 |
| updatedAt | DATETIME(3) | 是 | 更新时间 |
| version | INT | 是 | 乐观锁 |

`I(exam_order_id)`，`I(medical_technology_id)`，`I(exam_state)`。

### 5.3 ExamCheckIn — `exam_check_in`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| registrationId | BIGINT | 是 | 挂号单 |
| examOrderId | BIGINT | 是 | 申请总单 |
| examRequestId | BIGINT | 是 | 分项 |
| patientId | BIGINT | 是 | 患者 |
| checkInStatus | VARCHAR(16) | 是 | `CHECKED_IN` |
| checkedInAt | DATETIME(3) | 是 | 签到时间 |
| operatorDoctorId | BIGINT | 否 | 办理签到的医生 |

`U(exam_request_id)`。未缴费成功不得签到。

### 5.4 PharmacyCheckIn — `pharmacy_check_in`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| registrationId | BIGINT | 是 | 挂号单 |
| prescriptionId | BIGINT | 是 | 沈组处方 ID |
| prescriptionNo | VARCHAR(32) | 是 | 处方号 |
| patientId | BIGINT | 是 | 患者 |
| checkInStatus | VARCHAR(16) | 是 | `CHECKED_IN` |
| checkedInAt | DATETIME(3) | 是 | 签到时间 |

`U(prescription_no)`。仅 `pharmacyStatus=CONFIRMED` 的有效处方可签到。

### 5.5 Prescription — `prescription`

沈组处方头。药房状态按李组逻辑。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | `prescriptionId` |
| prescriptionNo | VARCHAR(32) | 是 | 处方号，建议 `CF` 前缀 |
| registrationId | BIGINT | 是 | 挂号单 |
| patientId | BIGINT | 是 | 患者 |
| doctorId | BIGINT | 是 | 开方门诊医生 |
| departmentId | BIGINT | 是 | 科室 |
| diagnosis | VARCHAR(1000) | 否 | 诊断快照 |
| examOrderId | BIGINT | 否 | 关联检查总单 |
| previousPrescriptionNo | VARCHAR(32) | 否 | 驳回或重开前的原处方号 |
| pharmacyStatus | VARCHAR(16) | 是 | 见 4.2 |
| payOrderNo | VARCHAR(32) | 否 | 药费缴费单号，药师同意后由李组回写 |
| payStatus | VARCHAR(24) | 否 | 余组支付状态 |
| checkInTime | DATETIME(3) | 否 | 药房签到时间 |
| callTime | DATETIME(3) | 否 | 叫号时间 |
| arriveTime | DATETIME(3) | 否 | 先到先得时间，取签到或叫号时间 |
| reviewResult | VARCHAR(16) | 否 | 药师最终决定：`PASS` / `REJECT` |
| reviewRemark | VARCHAR(500) | 否 | 审方说明 |
| returnReason | VARCHAR(500) | 否 | 驳回或缺药原因 |
| pharmacistId | BIGINT | 否 | 最终决定的药师 `doctorId` |
| dispensedAt | DATETIME(3) | 否 | 发药时间 |
| createdAt | DATETIME(3) | 是 | 创建时间 |
| updatedAt | DATETIME(3) | 是 | 更新时间 |
| version | INT | 是 | 乐观锁 |

`U(prescription_no)`，`I(registration_id, pharmacy_status)`，`I(patient_id, created_at)`。

同一挂号下允许因驳回/重开产生多张处方；同一时刻只允许一张处于药房流程中的有效处方。

### 5.6 PrescriptionItem — `prescription_item`

明细字段按李组规范。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| prescriptionId | BIGINT | 是 | 处方头 |
| drugId | BIGINT | 是 | 李组药品 ID |
| drugName | VARCHAR(128) | 是 | 药名快照 |
| drugUsage | VARCHAR(255) | 是 | 用法用量 |
| drugNumber | DECIMAL(12,3) | 是 | 数量 |
| drugPrice | DECIMAL(12,2) | 是 | 单价快照 |
| amount | DECIMAL(12,2) | 是 | 小计 |

`I(prescription_id)`，`I(drug_id)`。

### 5.7 病历与过敏史

病历继续使用沈组既有 `consultation_record`、`emr_record`、`emr_record_version`、`emr_signature`、`emr_archive`。

对李组只开放只读摘要，不把病历主表交给李组写。过敏史由沈组提供查询接口，返回：

| 字段 | 说明 |
| --- | --- |
| allergyStatus | `UNKNOWN` / `NONE_KNOWN` / `HAS_ALLERGY` |
| items[].allergyId | 过敏记录 ID |
| items[].allergyType | `DRUG` / `FOOD` / `OTHER` |
| items[].allergenName | 过敏原 |
| items[].reaction | 反应，可空 |
| items[].severity | `MILD` / `MODERATE` / `SEVERE` / `UNKNOWN` |
| items[].status | 记录状态 |

读取失败或 `UNKNOWN` 不得写成无过敏。

---

## 6. 李组实体明细

### 6.1 ExamDoctor — `exam_doctor`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| doctorId | BIGINT | 是 | 第一组 `Doctor.id` |
| departmentId | BIGINT | 是 | 所属科室 |
| onDuty | TINYINT(1) | 是 | 是否在岗 |
| serviceZone | VARCHAR(32) | 否 | 放射区 / 检验区 / 超声区 |

`U(doctor_id)`。姓名、账号以第一组医生档案为准。

### 6.2 Pharmacist — `pharmacist`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| doctorId | BIGINT | 是 | 第一组 `Doctor.id` |
| departmentId | BIGINT | 是 | 药房科室 |
| onDuty | TINYINT(1) | 是 | 是否在岗 |

`U(doctor_id)`。原 `pharmacy_staff.staffId` 不再作为业务主键。

### 6.3 MedicalTechnology — `medical_technology`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | `medicalTechnologyId` |
| techName | VARCHAR(128) | 是 | 项目名称 |
| techType | VARCHAR(16) | 是 | `CHECK` / `INSPECTION` |
| techPrice | DECIMAL(12,2) | 是 | 单价 |
| requiredEquipType | VARCHAR(32) | 否 | 所需仪器类型 |
| departmentId | BIGINT | 是 | 执行科室 |
| enabled | TINYINT(1) | 是 | 是否启用 |

### 6.4 MedicalEquipment — `medical_equipment`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| equipName | VARCHAR(128) | 是 | 仪器名称 |
| equipType | VARCHAR(32) | 是 | 仪器类型 |
| equipState | VARCHAR(16) | 是 | `IDLE` / `BUSY` / `MAINTENANCE` |
| onDuty | TINYINT(1) | 是 | 是否在岗 |
| dutyDoctorId | BIGINT | 否 | 值守检查医生 `doctorId` |
| departmentId | BIGINT | 是 | 所属科室 |

### 6.5 TechEquipmentRel — `tech_equipment_rel`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| medicalTechnologyId | BIGINT | 是 | 检查项目 |
| equipmentId | BIGINT | 是 | 可执行仪器 |
| enabled | TINYINT(1) | 是 | 是否启用 |

`U(medical_technology_id, equipment_id)`。

### 6.6 ExamExecution — `exam_execution`

李组执行副本。申请主数据仍在沈组，本表只保存执行过程。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| examOrderId | BIGINT | 是 | 沈组总单 |
| examRequestId | BIGINT | 是 | 沈组分项 |
| registrationId | BIGINT | 是 | 挂号单 |
| patientId | BIGINT | 是 | 患者 |
| medicalTechnologyId | BIGINT | 是 | 项目 |
| examType | VARCHAR(16) | 是 | `CHECK` / `INSPECTION` |
| requestInfo | VARCHAR(500) | 是 | 目的快照 |
| examState | VARCHAR(16) | 是 | 与沈组同步的业务状态 |
| equipmentId | BIGINT | 否 | 分诊仪器 |
| assignReason | VARCHAR(500) | 否 | 分诊原因 |
| examResult | TEXT | 否 | 结果 |
| resultFileId | BIGINT | 否 | 报告文件 |
| finishTime | DATETIME(3) | 否 | 完成时间 |
| executorDoctorId | BIGINT | 否 | 执行医生 `doctorId` |

`U(exam_request_id)`。

### 6.7 ExamQueue — `exam_queue`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| examRequestId | BIGINT | 是 | 检查项目 |
| equipmentId | BIGINT | 是 | 仪器 |
| queueNumber | INT | 是 | 排队序号 |
| queueState | VARCHAR(16) | 是 | `WAITING` / `CALLING` / `SERVING` / `DONE` |

`U(exam_request_id)`。

### 6.8 AiDiagnosisAdvice — `ai_diagnosis_advice`

只保存 AI 诊断，不直接写沈组病历，也不代替门诊医生开方。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | `adviceId` |
| examOrderId | BIGINT | 是 | 检查总单 |
| registrationId | BIGINT | 是 | 挂号单 |
| patientId | BIGINT | 是 | 患者 |
| diagnosisAdvice | TEXT | 是 | AI 诊断建议 |
| evidence | TEXT | 否 | 依据 |
| allergyStatus | VARCHAR(16) | 是 | 读取沈组过敏史后的状态快照 |
| status | VARCHAR(16) | 是 | `READY` / `FAILED` |
| createdAt | DATETIME(3) | 是 | 生成时间 |

### 6.9 PharmacyQueue — `pharmacy_queue`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| prescriptionNo | VARCHAR(32) | 是 | 沈组处方号 |
| patientId | BIGINT | 是 | 患者 |
| queueNumber | INT | 是 | 排队序号 |
| queueState | VARCHAR(16) | 是 | `WAITING` / `CALLING` / `SERVING` / `DONE` |
| checkInTime | DATETIME(3) | 是 | 沈组药房签到时间 |

`U(prescription_no)`。

### 6.10 PharmacyReview — `pharmacy_review`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| prescriptionNo | VARCHAR(32) | 是 | 处方号 |
| pharmacistId | BIGINT | 是 | 药师 `doctorId` |
| aiSuggestion | VARCHAR(16) | 是 | AI 意见：`PASS` / `REJECT` / `UNCHECKED` |
| aiRemark | VARCHAR(1000) | 否 | AI 说明 |
| finalDecision | VARCHAR(16) | 是 | 药师最终决定：`PASS` / `REJECT` |
| finalRemark | VARCHAR(500) | 否 | 药师说明 |
| reviewedAt | DATETIME(3) | 是 | 决定时间 |

AI 意见不能直接改处方状态。最终状态以药师 `finalDecision` 为准。

### 6.11 PharmacyDispense — `pharmacy_dispense`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| prescriptionNo | VARCHAR(32) | 是 | 处方号 |
| payOrderNo | VARCHAR(32) | 是 | 余组缴费单号 |
| pharmacistId | BIGINT | 是 | 发药药师 |
| dispensedAt | DATETIME(3) | 是 | 发药时间 |
| stockDeducted | TINYINT(1) | 是 | 是否已扣库存 |

`U(prescription_no)`。同一处方只发药一次。

### 6.12 DrugInfo — `drug_info`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | `drugId` |
| drugName | VARCHAR(128) | 是 | 名称 |
| drugFormat | VARCHAR(64) | 否 | 规格 |
| drugPrice | DECIMAL(12,2) | 是 | 单价 |
| stockQuantity | DECIMAL(12,3) | 是 | 当前真实库存 |
| substituteGroup | VARCHAR(32) | 否 | 可替代分组 |
| enabled | TINYINT(1) | 是 | 是否启用 |

不预扣。门诊医生和药师看到的 `stockQuantity` 就是当前库存。

### 6.13 AiInvokeLog — `ai_invoke_log`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| id | BIGINT | 是 | 主键 |
| scene | VARCHAR(32) | 是 | `ASSIGN` / `DIAGNOSIS` / `PHARMACY_REVIEW` |
| bizId | VARCHAR(64) | 是 | `examRequestId` 或 `prescriptionNo` |
| requestSummary | TEXT | 否 | 脱敏后的输入摘要 |
| responseSummary | TEXT | 否 | 输出摘要 |
| success | TINYINT(1) | 是 | 是否成功 |
| createdAt | DATETIME(3) | 是 | 调用时间 |

---

## 7. 关系

```text
余组 Registration 1 ── N 沈组 ExamOrder 1 ── N 沈组 ExamRequest
李组 MedicalTechnology 1 ── N 沈组 ExamRequest
沈组 ExamRequest 1 ── 0..1 沈组 ExamCheckIn
沈组 ExamRequest 1 ── 0..1 李组 ExamExecution 1 ── 0..1 李组 ExamQueue

沈组 Prescription 1 ── N 沈组 PrescriptionItem N ── 1 李组 DrugInfo
沈组 Prescription 1 ── 0..1 沈组 PharmacyCheckIn
沈组 Prescription 1 ── 0..1 李组 PharmacyQueue
沈组 Prescription 1 ── N 李组 PharmacyReview
沈组 Prescription 1 ── 0..1 李组 PharmacyDispense

李组 ExamDoctor / Pharmacist N ── 1 余组 Doctor
```

---

## 8. 缺药打回（李组逻辑）

多名患者处方含同一种药且库存不足时：

1. 按药房签到/叫号时间先到先得。
2. 先到者在药师同意且缴费成功后扣库存发药。
3. 后到者若库存不足：不发药，必要时关闭未支付药费单；处方置 `RETURNED`。
4. 李组向沈组回写：原处方号、缺药药品、当前库存、退回原因。
5. 沈组通知门诊医生重新开方。
6. 新处方确认后，患者重新签到、叫号、审方、缴费、取药。

药师驳回走 `REJECTED`，缺药走 `RETURNED`，两者都回到门诊医生，但原因字段必须区分。

---

## 9. 与旧稿差异

| 旧稿 | 本文 |
| --- | --- |
| 李组保存 `prescription_order` / `prescription` | 处方主数据改由沈组维护 |
| 李组 `prescription` 表示明细 | 明细改为沈组 `prescription_item`，字段仍按李组 |
| 李组接收申请并生成 `examRequestId` | `examOrder` / `ExamRequest` 归沈组 |
| 检查类型 `EXAM`/`LAB`、`itemCode` | 改为 `CHECK`/`INSPECTION`、`medicalTechnologyId` |
| 缴费字段 `paymentId`、`UNPAID` | 改为余组 `payOrderNo`、`PENDING_PAYMENT`/`PAID`/`CLOSED`/`REFUNDED` |
| 检查医生、药师继承 `User` | 改为关联 `doctorId` |
| 过敏史向沈组旧路径读取且状态为 `LOADED`/`MISSING` | 沈组开放过敏接口，状态用 `UNKNOWN`/`NONE_KNOWN`/`HAS_ALLERGY` |
| 药房同意后直接扣库存 | 先同意，再调余组建缴费单，缴费成功后发药扣库存 |

---

## 10. 仍待余组确认、但不改变两组表归属的事项

1. 余组缴费 `bizType` 需新增检查费、药费类型；当前跨组文档只保证挂号费和住院结算。
2. 付款账号 `payerUserId` 必须是患者或授权代办，不能用医生账号。
3. 已支付后退款、未支付关闭，由业务发起方调用余组退款/关闭接口。

这三项确认前，两组仍按本文的 `payOrderNo` / `payStatus` 字段设计，不另造本地支付主表。
