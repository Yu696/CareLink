# CareLink 余组工程启动与接口开发

本阶段提供独立 Gateway、余组 Spring Boot 应用和 Vue 账号页面。三组通过网关进入各自服务，余组内部使用同一应用内的 Java 方法。排班、挂号、缴费和 AI 导诊各有开发目录，业务接口按 [四人分工](../docs/三组联合设计/10_余组四人分工.md) 继续实现。

## 1. 先跑通登录

在**仓库根目录**打开 PowerShell 7，准备 JDK 21、Maven 3.9、Node.js 22 或 24 和 npm。首次构建需要能访问 Maven Central 和 npm。

```powershell
pwsh -File .\backend\run-demo.ps1
```

脚本执行 Maven 测试打包和 npm ci，再启动两个 Java 进程和前端。启动后终端显示本次生成的临时密码，关闭窗口前请先按 Ctrl+C。已有最新 JAR 和 node_modules 时可用下面的命令快速启动。后端代码改动后请重新打包。

```powershell
pwsh -File .\backend\run-demo.ps1 -SkipBuild
```

若系统盘空间不足，附加 `-CacheDir "I:\大三实训\.carelink-build"` 或替换为自己的缓存目录。该参数仅对当前脚本设置 npm、Maven 缓存和临时目录。附加 `-Check` 可自动验证登录、查询身份和退出，随后停止三个进程。

| 用途 | 地址 | 检查方式 |
| --- | --- | --- |
| Web | [登录](http://127.0.0.1:5173/login) | 注册一个新患者，或使用临时账号 |
| 网关 | `http://127.0.0.1:8080` | 未登录请求 `GET /api/v1/auth/me` 应返回 401 |
| 余组 | [Swagger UI](http://127.0.0.1:8081/swagger-ui/index.html) | 登录后复制 data.token 到 Authorize 的 bearer 项，只填令牌 |

- `demo_patient` 为患者，`demo_doctor` 同时具有临床医生、检查检验医生及主治医师角色。管理员 `demo_admin` 登录后可浏览 11 项预置角色。
- `demo` 模式使用内存 H2 的三张身份表和本地会话，默认仅在回环地址运行。重启后本次注册的数据清空。这个模式不连接 MySQL、Redis 和 Nacos。不要和 `nacos` 同时启用。
- 直接运行余组主类时，选择 `demo` profile。未设置 `CARELINK_DEMO_PASSWORD` 将只加载角色，可自行注册患者。要运行完整业务表，请按第 4 节接入 MySQL。

## 2. 四人如何开发

| 工程 | 内容 |
| --- | --- |
| [carelink-common](carelink-common/) | Result、PageResult、ErrorCode、BusinessException、BaseEntity、请求追踪 |
| [carelink-api](carelink-api/) | COM-01 的 OpenFeign 客户端和响应对象，调用方按包启用 |
| [carelink-gateway](carelink-gateway/) | WebFlux 路由、跨域、身份检查、请求头处理 |
| [carelink-yu](carelink-yu/src/main/java/org/carelink/yu/) | Spring MVC、Spring Security、JWT、MyBatis-Plus、Flyway、Redis |
| [frontend](../frontend/src/) | Vue 3、TypeScript、Vite、Element Plus、Pinia、Axios 和路由守卫 |

在 `org.carelink.yu` 下按职责建类。杨维护 `schedule`，杰维护 `registration / patient / notification`，刘维护 `medicalstaff / payment`，余维护 `auth / system / file / ai / triage`。各包按需添加 controller、service、mapper、entity、dto。MyBatis 接口加 `@Mapper`，使用 Spring 注入的 Mapper 执行持久化。

组内通过 `SecurityUtils.currentUser()` 获取 BASE-01。Web 请求提供的 userId、角色与科室不能代替登录身份和业务授权。可直接运行[权限示例](carelink-yu/src/test/java/org/carelink/example/TeamAccessExample.java)对应的 [teamAccessExample 测试](carelink-yu/src/test/java/org/carelink/yu/AuthFlowTest.java)。[组员使用说明](../docs/yu/组员使用说明.md#first)列出了四人首批开发任务。

- `BaseEntity` 提供 Long 主键和创建、更新时间。API 中的 ID 使用字符串，数量与金额保持数值。实体中的时间点按 UTC 处理，DTO 使用 Instant 或带时区时间。
- `PageResult` 返回 items、page、size、total。查询层默认 page=1、size=20，上限 100。
- 对外统一返回 `code / message / data / traceId / timestamp`。业务异常使用 `BusinessException`。请求追踪头为 `X-Request-Id`。不要在日志记录密码、登录令牌和病历内容。
- 前端在 [main.ts](../frontend/src/main.ts) 注册路由。可复用 [session.ts](../frontend/src/session.ts) 的登录上下文和 [api.ts](../frontend/src/api.ts) 的拦截器。登录令牌按标签页保存在 sessionStorage，记住账号只保留用户名。后端始终独立鉴权。

各模块可在 `frontend/src` 下单独新建请求文件。以下示例调用已实现的 USER-07，需使用管理员账号。`request` 已包含 `/api/v1` 前缀，返回响应中的 `data`。

```ts
import { request, type Role } from './api'

export const enabledRoles = () => request<Role[]>('GET', '/roles?status=ENABLED')
```

## 3. 已实现入口

| 编号 | 方法与路径 | 调用规则 |
| --- | --- | --- |
| AUTH-01 | POST `/api/v1/auth/register` | username、password 必填，phone 可选。只分配 PATIENT，成功 HTTP 201 |
| AUTH-02 | POST `/api/v1/auth/login` | username、password，返回 token、userId、username、realName、roles |
| AUTH-03 | POST `/api/v1/auth/logout` | 注销当前 token |
| AUTH-04 | GET `/api/v1/auth/me` | 返回当前账号、脱敏电话及实时有效角色 |
| AUTH-05 | PUT `/api/v1/auth/password` | oldPassword、newPassword。成功后该账号所有旧登录失效 |
| USER-07 | GET `/api/v1/roles` | 仅管理员，支持 status 筛选 |
| COM-01 | GET `/internal/v1/users/{userId}` | 仅受信服务直连余组，返回 userId、realName、status |

注册账号暂定为 3～64 位英文字母、数字、点、下划线或短横线，按小写保存。新密码至少 8 个字符且 UTF-8 不超过 72 字节。只接受注册及登录两个公开 POST 入口。其余 Web 请求需传 `Authorization: Bearer <token>`。

网关仅提供 `/api/v1/**`、`/api/inpatient/v1/**`、`/api/li/v1/**`。网关会丢弃外部自报的身份头，并通过余组 AUTH-04 检查受保护请求，AUTH-04 本身只转发一次。沈、李组可以在受信网络通过 AUTH-04 复核 Bearer 凭证，仍需按资源校验业务关系。暂不分发余组 JWT 签名密钥。

服务凭据与用户登录凭据独立。分别设置 `CARELINK_SHEN_TOKEN` 和 `CARELINK_LI_TOKEN`，使用不同的至少 32 位随机值。调用方以 `X-Service-Token` 携带。患者接口另传经登录身份核验的 `X-Actor-User-Id`。沈组先验证住院业务归属，余组校验账号、岗位与业务依据。详见 [三组接口约定](../docs/三组联合设计/03_服务间公共接口.md#患者用途与必填组合)。

<a id="mysql"></a>
## 4. 连接真实 MySQL、Redis 和 Nacos

先按 [数据库说明](../database/README.md) 准备个人开发库。真实模式需要 Redis，可在有 Docker 的个人电脑上启动临时开发实例。

```powershell
docker run -d --name carelink-yu-redis-dev -p 127.0.0.1:16380:6379 redis:7.4.8
```

下次启动已有 Redis 用 `docker start carelink-yu-redis-dev`。下列命令演示如何在独立窗口启动个人库模式。密码读取自本机脚本生成的文件，JWT 密钥仅在本次启动中生成，重启后需重新登录。

```powershell
$env:MYSQL_PASSWORD = (Get-Content "$HOME/.carelink/yu-dev/mysql_app" -Raw).Trim()
$env:REDIS_PORT = "16380"
$env:CARELINK_JWT_KEY = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:CARELINK_DOCS = "true"
java -jar backend/carelink-yu/target/carelink-yu-0.1.0-SNAPSHOT.jar
```

第二个窗口启动网关，第三个窗口在 `frontend` 目录执行 `npm run dev`。真实模式的演示账号密码取自个人库 `demo_accounts.tsv`，与内存模式分开。

```powershell
java -jar backend/carelink-gateway/target/carelink-gateway-0.1.0-SNAPSHOT.jar
```

| 环境配置 | 默认值及用途 |
| --- | --- |
| MYSQL_HOST、MYSQL_PORT、MYSQL_USER、MYSQL_PASSWORD | 127.0.0.1、13307、carelink_app、必填。固定库名 carelink_yu |
| REDIS_HOST、REDIS_PORT、REDIS_PASSWORD | 127.0.0.1、6379、可选。会话生存期与 JWT 一致，默认 2 小时 |
| CARELINK_JWT_KEY | 至少 32 个随机字节的标准 Base64。正式联调由维护者配置并保密 |
| CARELINK_BIND、YU_PORT、GATEWAY_PORT | 127.0.0.1、8081、8080。仅在有访问控制的网络中调整监听地址 |
| CARELINK_WEB_ORIGIN | 允许的浏览器来源，默认 http://127.0.0.1:5173 |
| YU_URI、SHEN_URI、LI_URI | 静态路由默认指向本机 8081、8082、8083。后两项按实际服务地址调整 |
| CARELINK_DOCS | 普通模式默认关闭 Swagger，可在开发机开启 |

普通模式启动会加载仓库 [migration 目录](../database/migration/) 打包进 JAR 的全部迁移。**不要用个人分支连接共享库执行迁移**。由负责人升级共享库并执行 Flyway 校验。只在已由维护者完成迁移的环境，可设置 `SPRING_FLYWAY_ENABLED=false` 关闭启动时自动迁移。

需要服务注册时，在两个后端进程都启用 `SPRING_PROFILES_ACTIVE=nacos`，配置 `CARELINK_NACOS_ADDR`、`CARELINK_NACOS_USERNAME`、`CARELINK_NACOS_PASSWORD`，可另设 `CARELINK_NACOS_NAMESPACE` 与 `CARELINK_NACOS_GROUP`（默认 CARELINK）。Nacos Config 按服务名读取可选的 YAML，注册名为 carelink-yu 和 carelink-gateway。网关动态路由默认指向 carelink-yu、carelink-shen、carelink-li，沈、李组名称和网络地址待联调确认。确保各组可达注册的服务地址。个人测试请用单独分组，避免把本机地址注册到共享分组。

## 5. 构建和验证

先停止运行中的演示进程，保留 8080、8081、5173 三个端口供测试使用。后端测试覆盖鉴权、改密、角色、内部字段范围等，网关测试通过三个临时 HTTP 服务检查路由、跨域和身份头。浏览器测试自动启动已打包的 Java 应用和 Vite 预览，默认使用本机 Edge。

```powershell
mvn -f backend/pom.xml package
Set-Location frontend
npm ci
npm run build
npm run test:e2e
```

测试环境未安装 Edge 时可用 `npx playwright install chromium`，设置 `$env:PLAYWRIGHT_CHANNEL = "chromium"` 后再运行浏览器测试。代码、依赖锁文件和环境配置模板随仓库共享，运行日志、编译产物、令牌和密码不提交。
