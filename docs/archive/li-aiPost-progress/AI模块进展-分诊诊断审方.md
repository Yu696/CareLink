# 李组 AI 模块进展：分诊、诊断与审方

> 日期：2026-12-25  
> 分支：`li`  
> 提交：`3d5da1e feat(ai): 接入分诊、诊断与审方的公共AI能力`  
> 本次范围：本组 AI 模块三个场景 `ASSIGN`、`DIAGNOSIS`、`PHARMACY_REVIEW`，统一调用余组公共 AI-002。  
> 未纳入本次：检查入队、叫号、结果上传、药房入队/叫号、缴费、发药扣库存，以及“给门诊医生的用药建议 / 开方时库存内建议”。

本文是阶段实现记录，不是完整跨组契约。接口路径、字段和状态仍以 `docs/三组联合设计/` 及余组《AI 公共服务接口联调答复》为准。文中“已实现”只表示本地代码和自动化测试覆盖，不表示已经跨组联调或服务器部署。

## 1. 本次完成内容

### 1.1 职责边界

李组 AI 模块只做建议和本组落库，不替代医生或药师决定：

| 场景 | 入口 | 作用 | 失败处理 |
| --- | --- | --- | --- |
| `ASSIGN` | `POST /api/li/v1/exam-queue/assign` | 给已入队检查分项分配可用仪器 | 本地按负载最低兜底 |
| `DIAGNOSIS` | `GET /internal/li/v1/exam-orders/{examOrderId}/diagnosis-advice` | 全部项目完成后生成诊断建议，供门诊医生复核 | 记 `FAILED`，保留原始检查结果 |
| `PHARMACY_REVIEW` | `POST /api/li/v1/pharmacy-reviews/ai` | 对已有处方给出审方建议 | 记 `UNCHECKED`，最终仍由药师决定 |

硬规则：

- 三个场景都走余组 `POST /internal/v1/ai/structured`，`schemaVersion="1"`。
- 李组负责脱敏、候选校验和结果落库；不传姓名、证件、完整档案、模型密钥或系统提示词。
- AI 不改处方状态、不建缴费单、不扣库存。
- 过敏史读取失败不得写成无过敏。
- 每次调用写入 `ai_invoke_log`。

### 1.2 代码清单

| 位置 | 内容 |
| --- | --- |
| `controller/ExamAssignController.java` | `LI-WS-02` 检查分诊 |
| `controller/DiagnosisAdviceController.java` | `LI-AI-01` 查询 AI 诊断 |
| `service/ExamAssignService.java` | 候选仪器筛选、AI 分诊、本地兜底、回写沈组、写 `ai_invoke_log` |
| `service/DiagnosisAdviceService.java` | 结果齐全后生成诊断建议，写入 `ai_diagnosis_advice` |
| `service/PharmacyReviewService.java` | 审方输入改为余组联调答复结构 |
| `service/AiInvokeLogService.java` | 三个场景共用的 AI 留痕 |
| `port/AiStructuredPort.java` | 余组 AI-002 端口 |
| `port/EmrSummaryPort.java` | 沈组 SH-EMR-02 病历摘要端口 |
| `port/ExamExecutionWritebackPort.java` | 沈组 SH-EXAM-05 检查执行回写端口 |
| `client/` | AI-002、过敏史、病历摘要、检查回写、审方输出的 HTTP 适配器 |
| `config/CareLinkClientProperties.java` | 跨组基地址、token、超时配置绑定 |
| `config/ExternalPortConfiguration.java` | 配齐地址和 token 后走 HTTP；否则明确 503 |
| `dto/ai/`、`dto/ExamAssign*`、`dto/DiagnosisAdviceResponse.java`、`dto/PharmacyReviewAiInput.java` | 三个场景的请求/响应结构 |
| `mapper/AiDiagnosisAdviceMapper.java` | AI 诊断表读写 |
| 测试 | `ExamAssignServiceTest`、`DiagnosisAdviceServiceTest`、`AiModuleControllerTest`、`AiModuleWiringTest`，并更新 `PharmacyReviewServiceTest` |

没有改 SQL 和实体字段，没有新增 Maven 依赖。`application.yml` 本次未提交，联调地址和 token 留待服务器统一配置。

### 1.3 公共 AI 调用约定

请求：

```json
{
  "requestId": "li-assign-001",
  "sceneCode": "ASSIGN",
  "schemaVersion": "1",
  "input": {}
}
```

成功时从统一响应的 `data.output` 读取业务字段，同时记录 `modelVersion`、`promptVersion`。请求头使用 `X-Service-Token`。失败按 HTTP 状态和业务 `code` 处理，不自动重试：

| 场景 | HTTP | 李组处理 |
| --- | --- | --- |
| AI 不可用或超时 | 503 | 分诊本地兜底；诊断 `FAILED`；审方 `UNCHECKED` |
| 身份无效或场景未授权 | 403 | 同上，按场景降级 |
| 参数或版本错误 | 400 | 同上，按场景降级 |
| 输出结构不合规 | 422 | 同上，按场景降级 |

## 2. 已实现功能

### 2.1 AI 分诊 ASSIGN

`POST /api/li/v1/exam-queue/assign`  
必填请求头 `Idempotency-Key`。联合设计未给出完整入参，当前暂定：

```json
{ "examRequestId": "701" }
```

处理：

1. 检查执行任务必须已存在、未撤销、已入队，且 `examState=CHECKED_IN`、队列 `WAITING`。
2. 按项目与仪器匹配关系筛选候选：启用、在岗、非维修、科室和仪器类型匹配。
3. 调用 AI-002，`input.candidates[]` 含 `equipmentRef`、`projectType`、`load`。
4. 只接受候选集合中的 `equipmentRef`，并在分配前再次确认仪器仍可用。
5. AI 失败、输出不合法或仪器已不可用时，本地选择负载最低者；负载相同按设备代号排序。
6. 更新 `exam_execution`、`exam_queue`，`examState=ASSIGNED`，再调用沈组 `SH-EXAM-05` 回写。
7. 回写失败会回滚本地分诊结果，避免两边状态不一致。

返回 `data`：`examRequestId`、`examOrderId`、`equipmentId`、`equipmentRef`、`assignReason`、`examState`、`aiUsed`。

### 2.2 AI 诊断 DIAGNOSIS

`GET /internal/li/v1/exam-orders/{examOrderId}/diagnosis-advice`

处理：

1. 若已有 `READY` 建议，直接返回。
2. 总单下未撤销项目必须全部 `DONE` 且已有结果，否则 409，不生成。
3. 读取沈组过敏史，`purpose=EXAM_DIAGNOSIS`。失败或状态不是 `HAS_ALLERGY` / `NONE_KNOWN` 时不调用模型。
4. 读取沈组门诊病历摘要，组装脱敏 `patientSummary`。
5. 调用 AI-002，`input.results[]` 含 `name`、`value`，并附 `purpose`、`patientSummary`、`allergyStatus`。
6. 输出缺少 `diagnosisAdvice`，或 `missingFields` 非空，记 `FAILED`。
7. 建议只供门诊医生参考，不写病历，不生成正式处方。

返回 `data`：`adviceId`、`examOrderId`、`diagnosisAdvice`、`evidence`、`allergyStatus`、`status=READY/FAILED`。

### 2.3 AI 审方 PHARMACY_REVIEW

沿用已有 `POST /api/li/v1/pharmacy-reviews/ai`。本次把提交给余组的 `input` 改成联调答复结构：

```json
{
  "items": [
    {"drugName": "阿莫西林胶囊", "dose": "每次1粒，每日3次"}
  ],
  "diagnoses": ["急性咽炎"],
  "allergyStatus": "无已知过敏",
  "interactions": []
}
```

规则保持不变：

- 过敏史未获取、状态 `UNKNOWN`、诊断缺失、相互作用知识未覆盖时，不调用 AI，直接 `UNCHECKED`。
- AI 失败或 `aiSuggestion` 不在 `PASS/REJECT/UNCHECKED` 内，降级为 `UNCHECKED`，不会落成 `PASS`。
- 只写 AI 意见，不写药师最终决定。
- 最终 `PASS/REJECT` 仍由 `LI-WS-09` 药师作出。

## 3. 现有问题与待确认项

1. **余组 / 沈组基地址未配置。** 代码读取 `carelink.ai.base-url`、`carelink.shen.base-url`。本次没有提交 `application.yml`，服务器需要统一配置 `CARELINK_AI_BASE_URL`、`CARELINK_SHEN_BASE_URL`。未配置时对应调用明确失败，不伪造成功。
2. **服务 token 未配置。** 读取 `CARELINK_LI_SERVICE_TOKEN`，通过 `X-Service-Token` 传给余组和沈组。真实值不能写入仓库、日志或文档。
3. **尚未真实联调。** 本机没有余组 AI、沈组过敏史、病历摘要和检查回写服务，当前不能声称三个场景已经跨组跑通。
4. **分诊和诊断依赖检查主链数据。** 入队、叫号、结果上传由检查检验科负责。对应任务、队列、结果未写入时，AI 分诊和诊断会按缺数据失败。
5. **五个检查 Mapper 未随本次提交。** `ExamExecutionMapper`、`ExamQueueMapper`、`MedicalEquipmentMapper`、`MedicalTechnologyMapper`、`TechEquipmentRelMapper` 由检查检验科维护。仓库若还没有这些 Mapper，分诊和诊断代码会编译失败。
6. **`LI-WS-02` 入参是暂定的。** 当前只收 `examRequestId`。若前端或组内约定还要传医生 ID，需要再对齐。
7. **`LI-AI-01` 在查询时按需生成。** 联合设计只给了查询接口。当前实现是全部完成后，首次查询时生成并落库。若组内希望改成结果上传后立即生成，需要和检查主链负责人一起定触发点。
8. **工作站和内部接口鉴权仍未落地。** 与药房模块相同，登录、角色和服务身份方案还待确认。
9. **处方助手增量能力未做。** 检查完成后给门诊医生的用药建议、开方时的库存内建议，等联调时再和其他两组确认。
10. **李组业务错误码段仍未统一。** 当前通用错误继续沿用 HTTP 值。

## 4. 验证记录（2026-12-25，本机）

Java 21 下执行：

```bash
sh ./mvnw -B -ntp clean verify
```

结果：`BUILD SUCCESS`，`Tests run: 143, Failures: 0, Errors: 0, Skipped: 2`。

- 新增 `ExamAssignServiceTest` 3 个：AI 选中合法候选、AI 失败本地兜底、未入队拒绝分诊。
- 新增 `DiagnosisAdviceServiceTest` 3 个：全部完成后生成 `READY`、结果未齐拒绝生成、过敏史失败记 `FAILED` 且不调用 AI。
- 新增 `AiModuleControllerTest` 2 个、`AiModuleWiringTest` 1 个。
- `PharmacyReviewServiceTest` 17 个继续通过，并改为断言余组审方输入结构。
- 跳过的 2 个仍是真实 MySQL 条件集成测试，需设置 `CARELINK_MYSQL_IT=true` 并提供数据库账号后才会执行。

未验证：

- 余组 AI-002 真实调用。
- 沈组 SH-EMR-01、SH-EMR-02、SH-EXAM-05 真实调用。
- 检查主链写入真实任务、队列和结果后的端到端分诊/诊断。
- Linux 服务器部署和三组联调。

## 5. 后续开发注意

1. 先等检查检验科合入五个检查 Mapper，以及入队、结果上传，再做分诊和诊断联调。
2. 服务器统一配置基地址和 token，不要把真实值补进本次代码提交。
3. 联调时先确认余组 AI-002 三个场景的 `input/output` 与当前实现一致，再打开真实 HTTP 适配器。
4. 分诊失败必须继续走本地兜底；诊断失败必须保留原始检查结果；审方失败必须保持 `UNCHECKED`。
5. 不要让 AI 直接改处方、收费或库存。药师决定、缴费、发药仍走原药房流程。
6. 过敏史、病历摘要读取失败时，继续按未获取处理，不能补造成功结果。
7. 后续若做处方建议增量接口，需要余组新登记场景，并与沈组确认是否接入；不要改现有开方和审方主链。
8. 补鉴权前，不要把当前接口描述成已可对外部署开放。

## 6. 主要文件索引

- `src/main/java/com/carelink/li/controller/ExamAssignController.java`
- `src/main/java/com/carelink/li/controller/DiagnosisAdviceController.java`
- `src/main/java/com/carelink/li/service/ExamAssignService.java`
- `src/main/java/com/carelink/li/service/DiagnosisAdviceService.java`
- `src/main/java/com/carelink/li/service/PharmacyReviewService.java`
- `src/main/java/com/carelink/li/client/HttpAiStructuredAdapter.java`
- `src/main/java/com/carelink/li/config/CareLinkClientProperties.java`
- `src/main/java/com/carelink/li/config/ExternalPortConfiguration.java`
- `src/test/java/com/carelink/li/service/ExamAssignServiceTest.java`
- `src/test/java/com/carelink/li/service/DiagnosisAdviceServiceTest.java`
