# 李组 × 沈组统一设计 — 接口文档

> **文档版本**：v1.0  
> **日期**：2026-12-21  
> **配套文档**：[li-shen统一_实体类与数据库设计.md](./li-shen统一_实体类与数据库设计.md)  
> **依据**：双方 2026-12-21 已确认口径。旧接口文档中与本文冲突的路径、字段、调用方向，一律以本文为准。

---

## 1. 统一约定

| 项 | 约定 |
| --- | --- |
| 认证 | `Authorization: Bearer <token>`；跨组内部接口使用服务身份 |
| 响应 | `{ code, message, data, traceId, timestamp }`，成功 `code=200` |
| ID | JSON 中一律字符串 |
| 时间 | ISO 8601，带偏移 |
| 金额 | 元，两位小数 |
| 写幂等 | 写接口传 `Idempotency-Key`，长度 1～64 |
| 分页 | `page=1`、`size=20`，返回 `items/page/size/total` |
| 失败 | 显式失败，不补造过敏史、检查结果、支付成功 |

路径前缀：

| 提供方 | 前缀 | 用途 |
| --- | --- | --- |
| 沈组前端/医生站 | `/api/inpatient/v1` | 门诊医生开单、开方、签到、病历 |
| 沈组对李组 | `/internal/shen/v1` | 申请查询、签到查询、病历、过敏史、状态回写 |
| 李组对沈组/医生站 | `/internal/li/v1` | 项目字典、执行结果、AI 诊断、药品库存、药房审核回写 |
| 李组药房/检查前端 | `/api/li/v1` | 本组工作站 |
| 余组缴费 | `/internal/v1/pay/orders` | 统一缴费 |

字段后 `?` 表示可空。未标注的输入为必填。

---

## 2. 责任划分

| 能力 | 提供方 | 调用方 |
| --- | --- | --- |
| 检查项目字典、取价 | 李组 | 沈组建单前 |
| 创建/提交/取消检查申请 | 沈组 | 门诊医生站 |
| 检查缴费建单、查单 | 余组 | 沈组 |
| 检查分项签到、药房签到 | 沈组 | 患者/医生站写入；李组查询 |
| 接收已缴费申请并执行 | 李组 | 沈组在 `payStatus=PAID` 后推送 |
| 回传结果和 AI 诊断 | 李组 | 沈组/门诊医生查询 |
| 病历摘要、过敏史 | 沈组 | 李组 |
| 开处方、保存处方、归档病历 | 沈组 | 门诊医生站 |
| 药品目录、库存、相互作用 | 李组 | 沈组开方前、药房内部 |
| 药房入队、叫号、AI 审方、药师决定 | 李组 | 药房工作站 |
| 药费建单、查单 | 余组 | 李组在药师同意后 |
| 发药扣库存 | 李组 | 确认余组 `PAID` 后 |
| 驳回/缺药打回 | 李组回写沈组 | 沈组通知门诊医生重开 |

---

## 3. 李组提供

### 3.1 项目字典

#### LI-CAT-01 查询检查检验项目

`GET /internal/li/v1/medical-technologies`

Query：`techType?`=`CHECK|INSPECTION`，`keyword?`，`enabled?=true`，`page?`，`size?`

`data.items[]`：

| 字段 | 说明 |
| --- | --- |
| medicalTechnologyId | 项目 ID |
| techName | 名称 |
| techType | `CHECK` / `INSPECTION` |
| techPrice | 单价 |
| requiredEquipType | 所需仪器类型 |
| departmentId | 执行科室 |
| enabled | 是否启用 |

#### LI-CAT-02 查询单个项目

`GET /internal/li/v1/medical-technologies/{medicalTechnologyId}`

沈组建单必须以本接口返回的名称、类型、单价做快照，不得信任前端改价。

### 3.2 接收已缴费申请

#### LI-EXAM-01 接收执行任务

`POST /internal/li/v1/exam-executions`

仅当沈组已确认 `payStatus=PAID` 后调用。李组按 `examRequestId` 幂等接收。

```json
{
  "examOrderId": "7001",
  "examOrderNo": "EO20261221001",
  "registrationId": "1001",
  "patientId": "88",
  "doctorId": "10",
  "payOrderNo": "PAY20261221001",
  "payStatus": "PAID",
  "items": [
    {
      "examRequestId": "701",
      "medicalTechnologyId": "21",
      "examType": "INSPECTION",
      "requestInfo": "排查感染",
      "itemName": "血常规",
      "itemPrice": 25.00,
      "quantity": 1
    }
  ]
}
```

成功 `data`：`examOrderId`、`acceptedRequestIds[]`。

未支付、已退款、项目不存在时拒绝。李组不在本接口创建申请单，也不创建缴费单。

### 3.3 结果与 AI 诊断

#### LI-EXAM-02 按挂号查询检查报告

`GET /internal/li/v1/exam-reports?registrationId=`

#### LI-EXAM-03 按挂号查询检验结果

`GET /internal/li/v1/lis-results?registrationId=`

#### LI-EXAM-04 按分项查询

`GET /internal/li/v1/exam-requests/{examRequestId}/result`

`data`：

| 字段 | 说明 |
| --- | --- |
| examRequestId | 分项 ID |
| examOrderId | 总单 ID |
| examType | `CHECK` / `INSPECTION` |
| examState | 业务状态 |
| examResult | 结果；未完成则为空 |
| resultFileId | 报告文件 |
| finishTime | 完成时间 |
| pending | 未完成时为 `true` |

未完成标记待回报，不补造结果。

#### LI-AI-01 查询 AI 诊断

`GET /internal/li/v1/exam-orders/{examOrderId}/diagnosis-advice`

全部项目 `DONE` 后可生成。`data`：

| 字段 | 说明 |
| --- | --- |
| adviceId | 建议 ID |
| examOrderId | 总单 |
| diagnosisAdvice | AI 诊断 |
| evidence | 依据 |
| allergyStatus | 沈组过敏状态快照 |
| status | `READY` / `FAILED` |

AI 诊断只供门诊医生参考，不直接写病历，也不直接生成正式处方。

### 3.4 药品与库存

#### LI-DRUG-01 药品列表

`GET /internal/li/v1/drugs?keyword?`

#### LI-DRUG-02 单个药品

`GET /internal/li/v1/drugs/{drugId}`

`data`：`drugId`、`drugName`、`drugFormat`、`drugPrice`、`stockQuantity`、`substituteGroup`

#### LI-DRUG-03 批量库存校验

`POST /internal/li/v1/drugs/stock-check`

```json
{
  "items": [
    { "drugId": "5", "drugNumber": 1 }
  ]
}
```

`data`：`enough`，`shortageItems[{drugId, drugName, drugNumber, stockQuantity}]`  
只校验，不锁定库存。

#### LI-DRUG-04 相互作用校验

`POST /internal/li/v1/drugs/interaction-check`

知识不足时返回 `unchecked=true`，不得返回“无相互作用”。

### 3.5 李组工作站内部接口

前缀 `/api/li/v1`。这些接口由李组前端调用。

| 编号 | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| LI-WS-01 | POST | `/exam-queue/enqueue` | 确认沈组已签到且已缴费后入检查队列 |
| LI-WS-02 | POST | `/exam-queue/assign` | 分诊；AI 失败则本地兜底 |
| LI-WS-03 | POST | `/exam-queue/call` | 检查医生叫号，入参 `equipmentId`、`doctorId` |
| LI-WS-04 | POST | `/exam-results` | 上传结果，并回写沈组 |
| LI-WS-05 | POST | `/pharmacy-queue/enqueue` | 确认沈组药房签到后入队 |
| LI-WS-06 | GET | `/pharmacy-queue` | 候药队列 |
| LI-WS-07 | POST | `/pharmacy-queue/call` | 药师叫号，入参 `doctorId` |
| LI-WS-08 | POST | `/pharmacy-reviews/ai` | 生成 AI 审方意见 |
| LI-WS-09 | POST | `/pharmacy-reviews/decision` | 药师最终决定 |
| LI-WS-10 | POST | `/pharmacy-payments` | 药师同意后向余组创建药费单 |
| LI-WS-11 | POST | `/pharmacy-dispenses` | 确认已缴费后发药并扣库存 |

#### LI-WS-01 入参

```json
{
  "registrationId": "1001",
  "examRequestId": "701"
}
```

先调沈组 `SH-CHK-02`。未签到或 `payStatus!=PAID` 则失败。

#### LI-WS-04 入参

```json
{
  "examRequestId": "701",
  "examResult": "双肺纹理增粗，未见明显实变影",
  "resultFileId": "9001",
  "executorDoctorId": "31"
}
```

上传成功后调用沈组 `SH-EXAM-05` 回写结果，并将 `examState` 更新为 `DONE`。

#### LI-WS-09 入参

```json
{
  "prescriptionNo": "CF20261221001",
  "pharmacistId": "41",
  "finalDecision": "PASS",
  "finalRemark": "同意发药"
}
```

- `PASS`：回写沈组 `pharmacyStatus=REVIEWED`，随后可建缴费单。
- `REJECT`：不建缴费单，回写 `REJECTED` 和原因。

#### LI-WS-11 入参

```json
{
  "prescriptionNo": "CF20261221001",
  "payOrderNo": "PAY20261221088",
  "pharmacistId": "41"
}
```

处理顺序：向余组确认 `PAID` → 按签到/叫号时间处理争药 → 库存足够则扣库存并发药 → 回写沈组 `DISPENSED`。库存不足则不发药，回写 `RETURNED`。

---

## 4. 沈组提供

### 4.1 门诊医生开检查/检验

前缀 `/api/inpatient/v1`。申请字段按李组规范。

| 编号 | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| SH-EXAM-01 | POST | `/outpatient-visits/{registrationId}/exam-orders` | 创建检查/检验申请 |
| SH-EXAM-02 | POST | `/exam-orders/{examOrderId}/submit` | 提交并向余组创建检查缴费单 |
| SH-EXAM-03 | POST | `/exam-orders/{examOrderId}/sync-payment` | 查询余组支付结果并更新本地 |
| SH-EXAM-04 | GET | `/exam-orders/{examOrderId}` | 查询申请、分项、缴费状态 |
| SH-EXAM-05 | POST | `/internal/shen/v1/exam-requests/{examRequestId}/execution` | 李组回写分诊/执行/结果 |
| SH-EXAM-06 | POST | `/exam-orders/{examOrderId}/cancel` | 取消未执行申请 |

#### SH-EXAM-01 入参

```json
{
  "clinicalDiagnosis": "急性支气管炎待排",
  "items": [
    {
      "medicalTechnologyId": "21",
      "examType": "INSPECTION",
      "requestInfo": "排查感染",
      "quantity": 1
    },
    {
      "medicalTechnologyId": "35",
      "examType": "CHECK",
      "requestInfo": "排查肺部感染",
      "quantity": 1
    }
  ]
}
```

沈组调用李组 `LI-CAT-02` 校验项目，生成 `examOrderId`、`examRequestId`，初始 `examState=OPENED`。  
`examType` 必须与字典中的 `techType` 一致。

#### SH-EXAM-02 入参

```json
{
  "version": 0,
  "payerUserId": "5001"
}
```

沈组按分项金额汇总后调用余组 `PAY-C01`。明细 `sourceId` 使用 `examRequestId`。成功后写入 `payOrderNo`，`payStatus=PENDING_PAYMENT`，分项 `examState=PENDING_PAY`。

#### SH-EXAM-03

向余组 `PAY-C02` 核验：`payOrderNo`、患者、金额、`payStatus=PAID`。通过后分项进入 `PAID`，再调用李组 `LI-EXAM-01` 推送执行任务。

#### SH-EXAM-04 返回 `ExamOrderView`

| 字段 | 说明 |
| --- | --- |
| examOrderId / examOrderNo | 总单 |
| registrationId / patientId / doctorId | 关联 |
| clinicalDiagnosis | 诊断 |
| payOrderNo / payStatus / totalAmount | 缴费 |
| adviceStatus | AI 诊断状态 |
| items[] | 分项列表 |
| items[].examRequestId | 分项 ID |
| items[].medicalTechnologyId | 项目 |
| items[].examType | `CHECK` / `INSPECTION` |
| items[].requestInfo | 目的 |
| items[].examState | 业务状态 |
| items[].checkInStatus | 签到状态 |
| items[].examResult | 结果 |
| items[].resultFileId | 报告 |
| version | 版本 |

#### SH-EXAM-05 李组回写

```json
{
  "examState": "DONE",
  "equipmentId": "12",
  "assignReason": "超声区最短队列",
  "examResult": "双肺纹理增粗，未见明显实变影",
  "resultFileId": "9001",
  "finishTime": "2026-12-21T15:20:00+08:00",
  "executorDoctorId": "31"
}
```

只允许李组回写执行字段。申请主数据、缴费字段仍由沈组维护。

### 4.2 签到

门诊就诊签到继续使用沈组既有门诊签到能力。李组入队依赖下面两个查询接口。

| 编号 | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| SH-CHK-01 | POST | `/exam-requests/{examRequestId}/check-in` | 检查分项签到 |
| SH-CHK-02 | GET | `/internal/shen/v1/exam-requests/{examRequestId}/check-in` | 李组查询检查签到 |
| SH-CHK-03 | POST | `/prescriptions/{prescriptionNo}/check-in` | 药房签到 |
| SH-CHK-04 | GET | `/internal/shen/v1/prescriptions/{prescriptionNo}/check-in` | 李组查询药房签到 |

#### SH-CHK-02 返回

```json
{
  "examRequestId": "701",
  "registrationId": "1001",
  "checkInStatus": "CHECKED_IN",
  "checkedInAt": "2026-12-21T14:02:00+08:00",
  "payStatus": "PAID",
  "examState": "CHECKED_IN"
}
```

#### SH-CHK-04 返回

```json
{
  "prescriptionNo": "CF20261221001",
  "registrationId": "1001",
  "checkInStatus": "CHECKED_IN",
  "checkedInAt": "2026-12-21T16:10:00+08:00",
  "pharmacyStatus": "CHECKED_IN"
}
```

未签到时 `checkInStatus=NOT_CHECKED_IN`，李组不得入队。

### 4.3 病历与过敏史

| 编号 | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| SH-EMR-01 | GET | `/internal/shen/v1/patients/{patientId}/allergies` | 过敏史 |
| SH-EMR-02 | GET | `/internal/shen/v1/outpatient-visits/{registrationId}/emr-summary` | 门诊病历摘要 |
| SH-EMR-03 | GET | `/internal/shen/v1/patients/{patientId}/emr-history` | 必要历史病历摘要 |

Query 均需带业务依据：`purpose=EXAM_DIAGNOSIS|PHARMACY_REVIEW`，以及 `registrationId`。

#### SH-EMR-01 返回

```json
{
  "patientId": "88",
  "allergyStatus": "HAS_ALLERGY",
  "items": [
    {
      "allergyId": "301",
      "allergyType": "DRUG",
      "allergenName": "青霉素",
      "reaction": "皮疹",
      "severity": "MODERATE",
      "status": "CONFIRMED"
    }
  ]
}
```

查询失败返回错误，不返回空数组冒充无过敏。

#### SH-EMR-02 返回

`registrationId`、`patientId`、`doctorId`、`chiefComplaint`、`presentIllness`、`physicalExam`、`initialDiagnosis`、`recordStatus`。  
只给李组 AI 诊断和药房审方所需摘要，不返回无关隐私字段。

### 4.4 处方与归档

处方主数据由沈组维护。明细字段按李组规范。

| 编号 | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| SH-RX-01 | POST | `/outpatient-visits/{registrationId}/prescriptions` | 门诊医生开方 |
| SH-RX-02 | GET | `/prescriptions/{prescriptionId}` | 查询处方 |
| SH-RX-03 | GET | `/outpatient-visits/{registrationId}/prescriptions` | 按挂号查询处方 |
| SH-RX-04 | POST | `/prescriptions/{prescriptionId}/cancel` | 取消尚未进入药房流程的处方 |
| SH-RX-05 | POST | `/prescriptions/{prescriptionId}/archive-emr` | 开方后归档病历 |
| SH-RX-06 | GET | `/internal/shen/v1/prescriptions/{prescriptionNo}` | 李组按处方号读取处方 |
| SH-RX-07 | POST | `/internal/shen/v1/prescriptions/{prescriptionNo}/pharmacy-status` | 李组回写药房状态 |

#### SH-RX-01 入参

```json
{
  "diagnosis": "急性支气管炎",
  "examOrderId": "7001",
  "previousPrescriptionNo": null,
  "items": [
    {
      "drugId": "5",
      "drugUsage": "每次 1 粒，每日 3 次",
      "drugNumber": 1
    }
  ]
}
```

沈组开方前调用李组 `LI-DRUG-02`、`LI-DRUG-03`、`LI-DRUG-04`，以及本组过敏史接口。保存时写入药品名称和单价快照，`pharmacyStatus=CONFIRMED`。  
驳回或重开时必须带 `previousPrescriptionNo`。

#### SH-RX-05

开方成功后归档当次门诊病历。药房同意并发药后，不修改已归档病历。

#### SH-RX-06 返回

处方头全部业务字段 + `items[]`（`drugId`、`drugName`、`drugUsage`、`drugNumber`、`drugPrice`、`amount`）。

#### SH-RX-07 李组回写

```json
{
  "pharmacyStatus": "WAIT_PAY",
  "payOrderNo": "PAY20261221088",
  "payStatus": "PENDING_PAYMENT",
  "pharmacistId": "41",
  "reviewResult": "PASS",
  "reviewRemark": "同意发药",
  "returnReason": null,
  "checkInTime": "2026-12-21T16:10:00+08:00",
  "callTime": "2026-12-21T16:18:00+08:00"
}
```

允许回写的状态：`CHECKED_IN`、`CALLED`、`REVIEWED`、`WAIT_PAY`、`DISPENSED`、`REJECTED`、`RETURNED`。  
`REJECTED` / `RETURNED` 时 `returnReason` 必填。沈组据此通知门诊医生重开。

---

## 5. 两组调用余组缴费

统一使用余组接口，不在李组或沈组另建支付主表。

| 编号 | 方法 | 路径 | 调用方 | 时机 |
| --- | --- | --- | --- | --- |
| PAY-C01 | POST | `/internal/v1/pay/orders` | 沈组 | 提交检查申请后 |
| PAY-C01 | POST | `/internal/v1/pay/orders` | 李组 | 药师同意处方后 |
| PAY-C02 | GET | `/internal/v1/pay/orders/{payOrderNo}` | 沈组 / 李组 | 放行检查执行、发药前 |
| PAY-C03 | POST | `/internal/v1/pay/refunds` | 原建单方 | 已支付后取消 |

建议 `bizType`：

| 业务 | bizType | bizOrderNo |
| --- | --- | --- |
| 检查检验费 | `EXAM_ORDER` | `examOrderNo` |
| 药费 | `PRESCRIPTION` | `prescriptionNo` |

`PAY-C01` 关键入参：`bizType`、`bizOrderNo`、`userId`（付款账号）、`patientId`、`amount`、`title`、`items[]`。  
检查费明细 `sourceId=examRequestId`；药费明细 `sourceId=prescriptionItemId`。

`PAY-C02` 核验至少包括：`payStatus=PAID`、患者一致、金额一致、未退款。未知结果保持待核实，不得本地写成已支付。

当前余组跨组文档尚未正式开放 `EXAM_ORDER` / `PRESCRIPTION`。这是联调前置条件，但不改变“缴费统一调用余组”的归属。

---

## 6. 人员识别

检查医生、药师、门诊医生一律使用 `doctorId`。

| 能力 | 建议接口 | 用途 |
| --- | --- | --- |
| 按医生查询 | 余组 `COM-07 GET /internal/v1/doctors/{doctorId}` | 识别检查医生、药师、开方医生 |
| 登录账号映射 | 余组 `COM-09 GET /internal/v1/doctors/by-user/{userId}` | 登录后换取 `doctorId` |

李组 `exam_doctor`、`pharmacist` 只保存 `doctorId` 和本组扩展字段。叫号、审方、发药入参使用 `doctorId`，不再使用 `staffId`。

---

## 7. 调用时序

### 7.1 检查检验

```text
沈组 SH-EXAM-01 建单（OPENED）
  → 沈组 SH-EXAM-02 调余组 PAY-C01（PENDING_PAY / PENDING_PAYMENT）
  → 患者缴费
  → 沈组 SH-EXAM-03 调余组 PAY-C02，确认 PAID
  → 沈组 LI-EXAM-01 推送李组执行
  → 沈组 SH-CHK-01 分项签到
  → 李组 LI-WS-01 查询 SH-CHK-02 后入队
  → 李组分诊、叫号、LI-WS-04 上传结果
  → 李组 SH-EXAM-05 回写沈组
  → 全部完成后生成 AI 诊断
  → 门诊医生查询结果和 LI-AI-01
```

### 7.2 处方、归档、药房

```text
门诊医生 SH-RX-01 开方（CONFIRMED）
  → 沈组 SH-RX-05 归档病历
  → 沈组 SH-CHK-03 药房签到
  → 李组 LI-WS-05 查询 SH-CHK-04 后入队
  → 李组 LI-WS-07 叫号
  → 李组 LI-WS-08 生成 AI 审方意见
  → 药师 LI-WS-09 最终决定
       ├─ PASS → LI-WS-10 调余组 PAY-C01 → 患者缴费
       │         → LI-WS-11 确认 PAID 后发药扣库存
       │         → SH-RX-07 回写 DISPENSED
       │         → 已归档病历不改
       └─ REJECT → SH-RX-07 回写 REJECTED
                 → 门诊医生重新 SH-RX-01
  → 发药时若缺药 → SH-RX-07 回写 RETURNED → 门诊医生重开
```

---

## 8. 错误与门禁

| 场景 | 处理 |
| --- | --- |
| 项目字典不可用 | 沈组拒绝建单 |
| 检查未支付 | 不得签到，李组不得入队 |
| 检查未签到 | 李组不得入队 |
| 结果未完成 | 返回待回报，不补造 |
| 过敏史读取失败 | 标记失败，不得写成无过敏 |
| 药师未同意 | 不得创建药费单 |
| 药费未支付 | 不得发药、不得扣库存 |
| 库存不足 | 不发药，打回 `RETURNED` |
| 重复发药 | 按 `prescriptionNo` 幂等，不重复扣库存 |
| 药房同意后 | 不修改已归档病历 |

---

## 9. 与旧接口的替换关系

| 旧接口/写法 | 统一后 |
| --- | --- |
| 李组 `POST /api/exam/orders` 收单 | 沈组 `SH-EXAM-01` 建单，支付后 `LI-EXAM-01` 推送执行 |
| 李组生成 `examRequestId` | 沈组生成 |
| 李组创建检查缴费单 | 沈组调余组 `PAY-C01` |
| `paymentId` / `UNPAID` | `payOrderNo` / `PENDING_PAYMENT` |
| 李组 `POST /api/prescriptions/confirm` 保存正式处方 | 沈组 `SH-RX-01` 保存处方 |
| 沈组 `Q-01`～`Q-04` 本地处方明细用 `order_item` | 改为沈组处方接口 + `prescription_item`，明细字段按李组 |
| `GET /api/check-in/status` | 沈组 `SH-CHK-02` / `SH-CHK-04` |
| `GET /api/medical-record/history/{patientId}` | 沈组 `SH-EMR-01`～`03` |
| `GET /api/exam/reports`、`GET /api/lis/results` | 李组 `LI-EXAM-02`、`LI-EXAM-03` |
| 药师 `staffId`、检查医生 `userId` | 统一 `doctorId` |
| 药房同意后直接扣库存 | 同意 → 余组建单 → 缴费 → 发药扣库存 |

---

## 10. 联调验收

1. 沈组能按李组字典创建 `CHECK`/`INSPECTION` 申请，并生成 `examRequestId`。
2. 沈组调余组创建检查缴费单，未支付时李组不能入队。
3. 支付成功后李组收到执行任务；签到后可分诊、出结果。
4. 门诊医生能看到结果和 AI 诊断，并在沈组开方。
5. 开方后病历可归档。
6. 药房签到、入队、叫号后，药师能看到 AI 意见并做最终决定。
7. 同意后由李组调余组创建药费单；未缴费不能发药。
8. 缴费成功后发药扣库存，沈组处方状态变为 `DISPENSED`，归档病历不变。
9. 药师驳回或缺药时，沈组处方分别变为 `REJECTED` / `RETURNED`，门诊医生可重开。
10. 过敏史读取失败时，李组不得按无过敏处理。
