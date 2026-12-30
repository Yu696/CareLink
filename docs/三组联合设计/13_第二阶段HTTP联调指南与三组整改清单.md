# 第二阶段 HTTP 联调指南与三组整改清单

**先验证一条只读请求。** 沈组和李组各自在获准接入的电脑或服务容器中，使用本组凭据查询普通内科。收到 `departmentId="201"` 后，再测医生、患者和本组业务。固定 HTTP 地址可以直接用于 Apifox、Postman、OpenFeign 和 RestClient，无需等待 Nacos。

2026-12-27 核对的版本为余组 `2573e89`、沈组 `1095d93`、李组 `f771b15`。余组云端已部署，以下基础查询已在云服务器本机用两组身份验证。**跨机器入口尚未开放，Tailscale 地址和端口待余组发布。** 文中复用的账号、ID 和业务样例见 [模拟数据与联调用例](14_余组模拟数据与联调用例.md)。

## 1. 接入前准备

| 谁负责 | 要做什么 | 完成标志 |
| --- | --- | --- |
| 余组 | 在 Tailscale 私网提供受限的内部 HTTP 入口，按组私下分发服务凭据 | 两组分别收到实际根地址和自己的凭据，公网无法直接访问内部接口 |
| 沈组、李组 | 将发起请求的设备接入获授权的私网，在 Apifox 或 Postman 建立各自的私有环境 | 能从实际发起请求的设备执行第 2 节 |
| 三组 | 分开验证开发机和应用容器的连通性 | Apifox 成功后，后端也能用本组服务身份发出同样请求 |

在 Apifox 或 Postman 中设置下列变量。花括号表示变量引用，URL 末尾不加斜杠。

| 变量 | 值与用途 |
| --- | --- |
| `YU_BASE_URL` | 余组提供的内部 HTTP 根地址，格式为 `http://<余组私网地址>:<端口>`，不含 `/internal/v1` |
| `YU_SERVICE_TOKEN` | 余组分给调用方的服务凭据。沈组、李组各用自己的值，保存为私密变量 |
| `REGISTRATION_ID` | 成功挂号后取得，首次查科室无需设置 |

这里的变量名供测试工具使用，各组应用按第 4 节映射自己的配置。余组 Web 入口 `127.0.0.1:18082` 只供本机或 SSH 隧道使用，Nginx 会拦截 `/internal/**`。其他组机器上的 `localhost` 指向其自身。不要把 Web 入口、Nacos 地址或 Docker 容器 IP 填入 `YU_BASE_URL`。

## 2. 第一条请求和验收顺序

在 Apifox 新建 GET 请求，选择本组环境，填入 URL 和请求头。无需请求体。

```http
GET {{YU_BASE_URL}}/internal/v1/departments/201
X-Service-Token: {{YU_SERVICE_TOKEN}}
```

预期 HTTP 200，响应体的 `code` 为数字 `200`。以下摘录了本机实测字段。

```json
{
  "code": 200,
  "data": {
    "departmentId": "201",
    "departmentCode": "INTERNAL",
    "departmentName": "普通内科",
    "parentId": null,
    "status": "ENABLED"
  }
}
```

也可在已配置同名环境变量的 PowerShell 中执行。命令仅读取本地变量。

```powershell
$headers = @{ 'X-Service-Token' = $env:YU_SERVICE_TOKEN }
$response = Invoke-RestMethod -Method Get -Uri "$env:YU_BASE_URL/internal/v1/departments/201" -Headers $headers
$response.data
```

**以下路径都接在 `{{YU_BASE_URL}}/internal/v1` 后面，全部携带本组的 `X-Service-Token`。** JSON 请求另加 `Content-Type: application/json`。ID 以字符串传递和保存，避免前端丢失长整型精度。

| 顺序 | 方法与路径 | 预期 |
| --- | --- | --- |
| 1 | `GET /departments?enabled=true` | `data.items` 包含普通内科，启用目录也包含辅助部门 |
| 2 | `GET /doctors/by-user/1003` | `data.doctorId="3001"`，完成账号到医生的映射 |
| 3 | `GET /doctors/3001?departmentId=201&roleCode=DOCTOR&outpatientOnly=true` | 林知夏，科室关联的 `outpatientEnabled=true` |
| 4 | `POST /doctors/search`，请求体见下方 | `data.total=2`，结果包含陆婉清、许嘉木 |
| 5 | `GET /patients/2001/self`，另加 `X-Actor-User-Id: 1002` | `data.isSelf=true`。这个账号仅用于虚构本人测试 |
| 6 | 删除服务凭据后重发第一条科室请求 | HTTP 403，证明未授权访问被拒绝 |

```json
{
  "departmentIds": ["213"],
  "enabled": true,
  "roleCode": "DOCTOR",
  "outpatientOnly": true,
  "page": 1,
  "size": 10
}
```

## 3. 业务接口怎么接

| 调用场景 | 身份及约束 |
| --- | --- |
| 服务间调用余组 `/internal/v1/**` | 使用 `X-Service-Token` 原值，不加 `Bearer ` 前缀。服务凭据只在后端或私有测试工具使用 |
| 患者资料 | `basic`、`verify-access`、`batch`、`self` 还要传 `X-Actor-User-Id`。正式调用从已认证用户取得，不信任浏览器自填的操作人。按用途携带挂号、住院或申请依据，住院用途由沈组先验业务归属，余组验操作人角色与业务依据，详见 [03 授权规则](03_服务间公共接口.md#患者用途与必填组合) |
| 用户操作 `/api/v1/**` | 受保护接口使用 `Authorization: Bearer <用户登录令牌>`。签到、完成就诊等操作需要对应用户权限，服务令牌不能替代 |
| 缴费写入 | 建单、退款、关单传 `Idempotency-Key`。同一请求结果未知时用原键和原请求体重试，新操作换新键。只有本组获授权的业务类型可读写 |
| 公共 AI | `POST /internal/v1/ai/structured` 使用 `schemaVersion="1"`。流式对话走 `POST /internal/v1/ai/chat/stream`。只发脱敏的虚构数据，调用方无需持有模型密钥 |

完整契约见 [服务间公共接口](03_服务间公共接口.md)、[过敏史与三组门诊契约](08_过敏史与三组门诊契约.md) 和 [李组 AI 场景样例](../公共服务/AI公共服务接口联调答复-李组.md)。

## 4. 三组整改清单

下面按当前代码列出待办。**网络接入与代码整改可以并行。** 只测第 2 节时，拿到地址、凭据并接通网络即可。对应业务验收前再逐项完成下表。

### 余组 · 公共服务与网络

- [ ] 发布内部访问地址、授权设备范围和两组独立凭据。保留 Web 入口对内部路径的限制。先从两台调用机各验证一次科室查询。
- [ ] 和沈组确认操作人、住院授权及门诊用户登录的传递方式，分别验证有权访问与无权访问。
- [ ] 和李组确定检查报告归档方案。当前文件接口只允许沈组，文件类型也不接受 `REPORT`。若决定由李组直传，余组需补充限定为检查报告的读写权限、业务归属校验和幂等隔离，再由李组传操作人、正确扩展名和业务编号。

### 沈组 · 病历与医生工作台

- [ ] **切换联调配置。** 设置 `CARELINK_INTEGRATION_MODE=joint`，禁用本地演示登录和模拟数据初始化。将 `CARELINK_COMMON_BASE_URL`、`CARELINK_REGISTRATION_BASE_URL`、`CARELINK_PAY_BASE_URL`、`CARELINK_AI_BASE_URL` 指向余组实际根地址。`CARELINK_LI_BASE_URL` 指向李组确认的入口。
- [ ] **按目标服务发送认证头。** 在余组 Feign 客户端和流式 AI 客户端发送余组分配的 `X-Service-Token`。现有 `X-Internal-Service-Secret` 无法通过余组校验。不要向李组转发余组凭据。
- [ ] **补齐患者与挂号参数。** `CommonInternalFeignClient` 的本人查询将 `X-User-Id` 改为 `X-Actor-User-Id`，其他患者查询同样补齐操作人。`RegistrationInternalFeignClient` 的挂号摘要必传 `patientId`。签到和完成就诊单独验证用户身份。
- [ ] **与李组统一双向认证。** 沈组入站当前校验 `X-Internal-Service-Secret`，李组不同客户端分别发送服务令牌或用户 Bearer。两组需约定请求头、独立凭据和签名要求，先用过敏史查询做验证。

### 李组 · 检查与药房

- [ ] **配置已有客户端。** 对接余组 AI 使用 `CARELINK_AI_BASE_URL`、`CARELINK_AI_SERVICE_TOKEN`，检查工作站使用 `CARELINK_EXAM_YU_URL`、`CARELINK_EXAM_YU_TOKEN`。对接沈组时核对 `CARELINK_SHEN_BASE_URL` 和 `CARELINK_EXAM_SHEN_URL` 对应客户端的认证方式。
- [ ] **补齐八个真实 HTTP 调用。** `ExternalPortConfiguration` 中 COM-07 人员目录、PAY-C01～04 建单／查单／退款／关单、SH-CHK-04 药房签到、SH-RX-06 处方查询、SH-RX-07 药房状态回写目前固定返回“尚未配置”。填入地址仍需实现调用。
- [ ] **对齐双端口。** 药房默认 `8081`、检查默认 `8082`，跨端口请求可能返回 404。建议提供统一内部入口按路径分流。如保留两个入口，沈组客户端需分别配置。为 `/internal/li/v1/**` 补齐服务身份校验。
- [ ] **对齐人员和报告。** 建立工作站账号与余组 `userId`、`doctorId` 的映射。检查报告上传按余组确认的权限和文件格式联调。

## 5. 联调通过标准与排查

| 现象 | 优先检查 |
| --- | --- |
| 超时或连接被拒绝 | 实际调用设备是否接入私网，入口监听、访问策略和端口是否生效 |
| HTTP 401 / 403 | 区分用户令牌与服务凭据，检查所属组、业务权限、操作人及授权依据 |
| HTTP 404 | 检查是否误用 Web 入口、重复拼入路径、选错李组端口，或医生不符合门诊条件 |
| HTTP 200 但 `valid=false` | 挂号记录、患者、就诊日期或订单状态不匹配，详见模拟数据说明 |
| HTTP 409 / 503 | 前者核对幂等键、请求内容及业务状态，后者检查调用适配器和下游配置 |

沈、李两组分别记录测试时间、分支提交号、调用设备、接口、HTTP 状态、业务 `code`、`traceId` 和脱敏后的预期与实际结果。反馈截图隐藏凭据和个人信息。第 2 节的成功与拒绝用例通过后，分别验收沈组挂号核验、李组人员与药费调用、沈李双向处方查询和回写。

**后续 Nacos 阶段。** 余组网关当前查找 `carelink-yu`、`carelink-shen`、`carelink-li`，分组 `CARELINK`。沈组当前应用名为 `inpatient-emr-service`，李组为 `carelink-li-medtech`。三组需统一注册名或同步调整网关路由，确认相同命名空间和跨机可达的注册地址。沈组显式指定 URL 的 Feign 调用仍走固定地址，李组如需服务发现则另行接入客户端。
