# CareLink 余组数据库

余组使用一个 MySQL 8.4.8 库 `carelink_yu`，组内共享一个数据源。36 张业务表、477 个字段，另有 Flyway 自动创建的 `flyway_schema_history`。实体依据为 [三组联合设计 01](../docs/三组联合设计/01_三组总体实体类与字段.md#yu)。

## 组员本地启动

在仓库根目录打开 PowerShell。需要 Python 3.9+、运行中的 Docker（Linux 容器）和下载 Docker 镜像、Maven Central 文件的网络。首次执行下载 MySQL、Java 运行时、Flyway 和 JDBC 驱动，后两项会校验 SHA-256。

```powershell
python -m pip install bcrypt
python database/dev.py --demo
```

只需要表和基础字典时直接运行 `python database/dev.py`，不依赖 bcrypt。后续更新也用这条命令，它会启动原容器并执行待处理迁移。演示导入只允许在已完成 V11 且没有系统账号的库中执行，重复传 `--demo` 会提示并退出，已有账号和订单不被覆盖。

### 答辩演示

已完成 V13 和基础账号初始化的本地 MySQL，运行 `python database/demo/showcase.py --set-password`，按提示输入本次演示口令。可直接从基础版或下方精简版升级。展示版包含 39 个账号、17 个可挂号科室、34 名出诊医生和 100 条演示知识。后续运行 `python database/demo/showcase.py --refresh-slots` 只补未来 14 天缺少的班次。详见[医生账号和补号指南](demo/SHOWCASE.md)。

### 可选的本地导诊精简版

完成 V12 和基础演示账号初始化后，在项目根目录运行一次 `python database/demo/triage_demo.py`。它只接受带本地开发标签的容器和空知识库，在事务中写入 50 条演示索引、79 条科室关联、呼吸内科、消化内科和骨科各一位虚构医生。三位医生只用于排班展示，未分发登录密码。每个科室有导入次日北京时间 14 至 17 时的 12 个号，过期后由管理员新增并发布排班。运行 `python database/verify/check.py --demo` 核验。

V12 只建表和增加报告快照列。演示索引来自 [按条目附 NHS 原文链接的 SQL](../backend/carelink-yu/src/main/resources/demo-knowledge.sql)，仅供虚构病例实训，不能作为临床诊断或分诊依据。H2 demo 自动加载，未配置的 MySQL 库保持空库，不影响院内门诊推荐。仅启用的 DEMO 或 APPROVED 记录会参与匹配，禁止在真实患者环境导入演示数据。

| 项目 | 本地开发 | 云端联调 |
| --- | --- | --- |
| 地址 | 127.0.0.1:13307 | SSH 转发至 127.0.0.1:13306 |
| 数据库 / 用户 | carelink_yu / carelink_app | carelink_yu / carelink_app |
| 数据库密码文件 | 用户主目录下的 `.carelink/yu-dev/mysql_app` | 云端 `/opt/carelink/secrets/mysql_app` |
| 演示账号与当前密码 | 用户主目录下的 `.carelink/yu-dev/demo_accounts.tsv` | 云端 `/opt/carelink/secrets/demo_accounts.tsv` |
| 容器 / 数据卷 | carelink-yu-dev / carelink-yu-dev-data | carelink-mysql-1 / carelink_mysql_data |

本地查看凭据时仅在私人终端执行。不要把密码、哈希、云端 SSH 私钥或数据库备份提交到 Git。基础版为每个账号随机生成密码，答辩版可单独设置统一口令。数据库与应用账号分开。

```powershell
Get-Content "$HOME/.carelink/yu-dev/mysql_app"
Get-Content "$HOME/.carelink/yu-dev/demo_accounts.tsv"
docker stop carelink-yu-dev
docker start carelink-yu-dev
```

本地 Java 连接可用 `jdbc:mysql://127.0.0.1:13307/carelink_yu?sslMode=REQUIRED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`。应用使用独立环境变量传密码。演示密码采用 BCrypt 2a、强度 12，后端用匹配的 PasswordEncoder。

## 迁移与责任

| 迁移 | 表数 | 内容 | 维护人 |
| --- | ---: | --- | --- |
| V1 | 3 | 账号、角色、账号与角色关联 | 余 |
| V2 | 2 | 患者、就诊授权 | 杰 |
| V3 | 4 | 科室、医生、执业关系、护士 | 刘 |
| V4 | 1 | 号别与标准价 | 杨 |
| V5 | 1 | 通知 | 杰 |
| V6 | 1 | 文件元数据 | 余 |
| V7 | 8 | 诊室、班次、规则、周计划、排班、号源、任务与导入 | 杨 |
| V8 | 7 | AI 导诊会话、消息、症状、风险、结果与推荐 | 余 |
| V9 | 3 | 挂号单、候补和停诊记录 | 杰 |
| V10 | 4 | 缴费单、明细、模拟支付与全额退款 | 刘 |
| V11 | 0 | 11 个角色、6 个科室、3 个号别、3 个诊室、2 个班次模板 | 余统筹 |
| V12 | 2 | 疾病知识、疾病科室关联、导诊结果方向快照 | 余 |
| V13 | 0 | 风险记录增加可空的 risk_details 字段，历史记录保持原样 | 余 |

迁移只扫描 [migration](migration) 目录。后续变更从 `V14__描述.sql` 开始，提交前协商版本号，避免不同分支重复编号。组员自行维护本地库，联调库由负责人统一备份和升级。不要直接修改已执行脚本、删迁移历史或执行 clean。MySQL 的多条 DDL 可能部分成功，失败后先核对实际结构和备份。

## 演示与联调

[演示导入](demo/load_demo.py) 在单个事务中执行 [demo_data.sql](demo/demo_data.sql)，数据库中只保存密码哈希。所有用户、人员和号源均为模拟数据，基础字典及演示价格可在项目中调整。不要直接单独运行演示 SQL。

| 用户名 | 可供联调的身份和数据 |
| --- | --- |
| demo_admin | 管理员，账号 1001 |
| demo_patient | 账号 1002，默认本人 patientId 2001。患者 2002 未授权，用于测试拒绝访问 |
| demo_doctor | doctorId 3001，临床兼检查岗位。内科 201 开通门诊，检验科 204 关闭门诊 |
| demo_surgeon | doctorId 3002，外科 202 开通门诊 |
| demo_exam | doctorId 3003，检验科 204，无门诊资格 |
| demo_pharmacy | doctorId 3004，门诊药房 206，无门诊资格 |
| demo_nurse | nurseId 3201，内科，门诊与住院均可 |

内科排班 4101（普通号 10 元）、外科排班 4102（专家号 30 元）在导入次日的北京时间 08:00～12:00，各 16 个时段，每个时段 1 个号。演示排班不会自动滚动。过期后通过排班业务新建未来班次，保留历史订单。李组的在岗扩展档案、沈组的住院关系不在本库中创建。

## 约束与业务边界

- 业务主键使用 BIGINT，由服务生成并以字符串传给 Web。种子记录使用固定小 ID。时间点统一 UTC，班次模板和就诊日期按医院当地时间。文件只保存元数据。
- 原文档的 41 条唯一索引和 26 条普通索引全部保留。新增 3 条条件唯一索引，保证每个账号最多一个有效默认患者、每名患者最多一个有效本人关系、每名医生最多一个启用主科室。切换时先锁账号、患者或医生并取消旧标记，再设置新标记。存在有效执业关系时至少保留一个主科室由业务事务保证。
- 采用逻辑外键。开通门诊须核验 DOCTOR 和实际科室的有效关系。变更角色或执业资格前应处理受影响的排班及未完成订单。禁止跨组直接写表。
- 排班时按固定顺序锁定医生和诊室，再校验跨科室、跨日区间交叠。占号时检查班次与时段，使用带余量、状态和版本条件的更新。占号、挂号单和缴费单在本地事务内提交或回滚。支付成功不再扣号。
- 订单号、业务建单、支付和退款由唯一键兜底。明细按行四舍五入，合计及原单金额由业务核验。Redis 24 小时请求重放、身份权限与跨表业务规则仍需后端实现。

## 验证与运维

- `python database/dev.py --sandbox` 临时创建无网络的 MySQL，执行迁移、演示导入及 [约束与并发测试](verify/smoke.py)，结束后移除本次临时容器。该测试脚本同时校验容器名和标签，禁止在联调库做破坏性测试。
- `python database/verify/check.py --demo` 只读核对首次初始化状态。它检查字典和演示数据的初始数量，开发后主动修改这些记录可能触发差异。去掉 `--demo` 可只核对 V13 结构和基础字典。
- 有授权的维护者可在本机用 `ssh -N -L 127.0.0.1:13306:127.0.0.1:3306 carelink` 转发联调库，保持窗口打开。普通组员使用各自的本地库，无需获取服务器 root 密钥。
- 云端在 `/opt/carelink/database` 下运行 `bash flyway.sh info` 或 `bash flyway.sh validate`。备份并同步新增迁移后才运行 `bash flyway.sh migrate`。只读检查用 `MYSQL_CONTAINER=carelink-mysql-1 python3 verify/check.py --demo`。
- 使用 Flyway 11.7.2、Connector/J 9.7.0、Java 21 和 MySQL 8.4.8。该版 Flyway 会提示 MySQL 8.4 超出已测试版本，MySQL 还会提示整数显示宽度已弃用。保留实体文档的 TINYINT(1) 定义。本次实测见 [部署验证记录](VERIFICATION.md)。
