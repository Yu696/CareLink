# CareLink 公共 AI 服务接口联调答复 · 李组

> 针对李组 `ASSIGN` / `DIAGNOSIS` / `PHARMACY_REVIEW` 三场景的 input 结构、提示词、错误码与调用约定。

> V0.3 · 余组（[Yu696](https://github.com/Yu696)）回填 · 配套 [AI 公共服务接口需求清单](AI公共服务接口需求清单.md) 与 [08 三组门诊契约](../三组联合设计/08_过敏史与三组门诊契约.md)。

> 三场景均走 AI-002 结构化输出接口 `POST /internal/v1/ai/structured`，`schemaVersion` 统一为 `"1"`。

## 1. input 字段样例

> 仅传脱敏的实训数据。candidates、results、items 均为非空对象数组，每一项的必填字符串不得为空或全为空格。requestId 限 1～64 位英文字母、数字或 `_.:-`，input 紧凑 JSON 最长 48000 个 Java 字符。

### 1.1 ASSIGN（设备指派）

```json
{
  "requestId": "li-assign-001",
  "sceneCode": "ASSIGN",
  "schemaVersion": "1",
  "input": {
    "candidates": [
      {"equipmentRef": "EQ-01", "projectType": "CT", "load": 3},
      {"equipmentRef": "EQ-02", "projectType": "CT", "load": 1}
    ]
  }
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| candidates | array | 是 | 候选设备数组 |
| candidates[].equipmentRef | string | 是 | 设备代号（输出 `equipmentRef` 必须取自这里） |
| candidates[].projectType | string | 否 | 项目/设备类型 |
| candidates[].load | number | 否 | 当前负载 |

### 1.2 DIAGNOSIS（诊断建议）

```json
{
  "requestId": "li-diag-001",
  "sceneCode": "DIAGNOSIS",
  "schemaVersion": "1",
  "input": {
    "results": [
      {"name": "血常规-白细胞", "value": "12.3×10^9/L", "reference": "4.0-10.0×10^9/L"}
    ],
    "purpose": "复诊复查",
    "patientSummary": "中年男性，主诉乏力一周，无发热",
    "allergyStatus": "无已知过敏"
  }
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| results | array | 是 | 检查结果数组（数组，非对象） |
| results[].name | string | 是 | 检查项名称 |
| results[].value | string | 是 | 结果/所见（脱敏） |
| results[].reference | string | 否 | 参考范围 |
| purpose | string | 否 | 检查目的 |
| patientSummary | string | 否 | 患者摘要（脱敏） |
| allergyStatus | string | 否 | 过敏状态 |

### 1.3 PHARMACY_REVIEW（审方）

```json
{
  "requestId": "li-rx-001",
  "sceneCode": "PHARMACY_REVIEW",
  "schemaVersion": "1",
  "input": {
    "items": [
      {"drugName": "阿莫西林胶囊", "dose": "0.5g", "frequency": "每日3次", "route": "口服"}
    ],
    "diagnoses": ["上呼吸道感染"],
    "allergyStatus": "青霉素过敏",
    "interactions": ["阿莫西林与丙磺舒合用需注意"]
  }
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| items | array | 是 | 处方行数组（诊断/过敏/相互作用不放这里） |
| items[].drugName | string | 是 | 药品名 |
| items[].dose | string | 否 | 剂量 |
| items[].frequency | string | 否 | 频次 |
| items[].route | string | 否 | 给药途径 |
| diagnoses | array | 否 | 诊断列表，元素为非空字符串 |
| allergyStatus | string | 否 | 过敏状态 |
| interactions | array | 否 | 相互作用提示，元素为非空字符串。已检查且无提示传 []，未检查则省略 |

## 2. 提示词

公共服务维护场景提示词。诊断建议和审方使用 v3，设备分配使用 v2。诊断建议附带 JSON 示例，要求 diagnosisAdvice 和 evidence 各为一个字符串。请求仍使用 schemaVersion "1"。

| 场景 | 现有提示词 |
| --- | --- |
| ASSIGN | 只从 candidates 选取已有 equipmentRef，禁止虚构。负载齐全时选 load 最低者，同负载或负载不全时按候选顺序取首个符合条件者，reason 说明依据。 |
| DIAGNOSIS | 仅根据 results 整理待医生复核的建议，evidence 引用已提供的检查项与结果，不补造结果或下确诊结论。missingFields 为缺失字段名字符串数组。 |
| PHARMACY_REVIEW | 仅整理已给校验结果。aiSuggestion 限 PASS、REJECT、UNCHECKED，诊断、过敏或相互作用校验资料不足时必须为 UNCHECKED。interactions 字段存在且为空数组，表示已完成相互作用校验且未发现已知相互作用，应作为有效校验结果，不要仅因此返回 UNCHECKED。仅当 interactions 缺失、为 null，或输入明确说明未完成相互作用校验时，才属于相互作用校验资料不足。aiRemark 不超过 1000 字，warnings 为字符串数组，药师最终复核。 |

## 3. 成功响应

HTTP 200 时从 `data.output` 读取业务字段。示例对应第 1 节，版本与追踪信息以实际响应为准。

### ASSIGN

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "requestId": "li-assign-001",
    "modelVersion": "deepseek-flash",
    "promptVersion": "assign-v2",
    "output": {
      "equipmentRef": "EQ-02",
      "reason": "候选设备中负载最低"
    }
  },
  "traceId": "tr-demo",
  "timestamp": "2026-12-24T10:00:00Z"
}
```

### DIAGNOSIS

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "requestId": "li-diag-001",
    "modelVersion": "deepseek-flash",
    "promptVersion": "diagnosis-v3",
    "output": {
      "diagnosisAdvice": "请医生结合复查目的核对结果。",
      "evidence": "血常规-白细胞 12.3×10^9/L，参考范围 4.0-10.0×10^9/L",
      "missingFields": []
    }
  },
  "traceId": "tr-demo",
  "timestamp": "2026-12-24T10:00:00Z"
}
```

### PHARMACY_REVIEW

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "requestId": "li-rx-001",
    "modelVersion": "deepseek-flash",
    "promptVersion": "pharmacy_review-v3",
    "output": {
      "aiSuggestion": "UNCHECKED",
      "aiRemark": "相互作用提示未说明实际合用情况，需药师复核。",
      "warnings": [
        "请核对过敏记录和合用药物。"
      ]
    }
  },
  "traceId": "tr-demo",
  "timestamp": "2026-12-24T10:00:00Z"
}
```


- ASSIGN 的 equipmentRef 必须来自候选集合。李组在分配前再次确认设备可用，失败时按本地队列规则分配。
- DIAGNOSIS 的 evidence 是字符串，missingFields 是字符串数组。李组确认检查结果齐全后再调用，失败保留原始结果供医生复核。
- PHARMACY_REVIEW 的 aiSuggestion 仅允许 PASS、REJECT、UNCHECKED。aiRemark 最多 1000 个字符，warnings 为字符串数组。`interactions: []` 表示已完成相互作用校验且未发现已知相互作用，应作为有效校验结果。缺少非空 diagnoses、非空 allergyStatus 或 interactions 数组时，仅接受 UNCHECKED，其他建议返回 422。李组仍须校验资料是否真实完整，由药师作最终决定。

## 4. 失败状态码与响应体

| 场景 | HTTP | code | 处理建议 |
| --- | --- | --- | --- |
| AI 不可用或超时 | 503 | 41008 | 先降级，稍后按需重试 |
| 场景未授权或身份无效 | 403 | 403 | 检查 X-Service-Token 和场景授权 |
| 未知场景、必填项缺失、数组格式或版本错误 | 400 | 400 | 修正参数 |
| 请求编号、输入长度或脱敏检查失败 | 400 | 45001 | 检查 requestId 和脱敏内容 |
| 模型生成内容为非法 JSON、结构或枚举不合规 | 422 | 46001 | 设备本地分配、诊断落 FAILED、审方落 UNCHECKED |

DIAGNOSIS 首次输出格式有误且耗时不足 8 秒时，余组使用同一份脱敏输入和格式提示再生成一次，仍不合规则返回 422/46001。调用方不做自动重试。

按 HTTP 状态和业务 code 处理，避免依赖 message。失败时不自动重复提交，记录 traceId 便于排查。

```json
{"code":46001,"message":"智能输出不符合结构，请重试或转人工","data":null,"traceId":"tr-demo","timestamp":"2026-12-24T10:00:00Z"}
```

## 5. 调用地址与内部认证

| 项 | 值 |
| --- | --- |
| 结构化接口 | `POST /internal/v1/ai/structured` |
| 认证 | 请求头 `X-Service-Token: <LI token>` |
| 余组到 DeepSeek | 连接 5 秒，读取 60 秒 |
| 李组到余组 | 建议仅对公共 AI 的 Feign 客户端设置 connectTimeout=5000、readTimeout=75000，单位毫秒 |
| 未配置行为 | AI key 未配置返回 503/41008；token 未配置返回 403 |

LI token 为余组与李组共享的服务密钥，**由部署脚本随机生成、私下同步，不写入本仓库**。本地联调值另行告知；部署环境以服务器 `/opt/carelink/secrets/li_token` 生成为准。
