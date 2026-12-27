# CareLink 答辩演示数据

仅用于隔离的虚构数据环境。患者登录 `demo_patient`，管理员登录 `demo_admin`。先在预约挂号中选择明天或后天，按医生姓名搜索，再用对应医生账号演示接诊。护士使用 `demo_nurse`，检验使用 `demo_exam`，药师使用 `demo_pharmacy`。

## 出诊医生

| 科室 | 主治医师与账号 | 主任医师与账号 |
| --- | --- | --- |
| 201 普通内科 | 林知夏 `demo_doctor` | 江安平 `demo_internal_b` |
| 202 普通外科 | 宋怀川 `demo_surgeon` | 孟明哲 `demo_surgery_b` |
| 203 儿科 | 谢童心 `demo_pediatrics_a` | 乔念安 `demo_pediatrics_b` |
| 207 呼吸内科 | 季清和 `demo_triage_0` | 白映雪 `demo_resp_b` |
| 208 消化内科 | 傅文博 `demo_triage_1` | 余嘉宁 `demo_gi_b` |
| 209 骨科 | 齐远志 `demo_triage_2` | 韩秋实 `demo_ortho_b` |
| 210 神经内科 | 方知远 `demo_neuro_a` | 秦沐阳 `demo_neuro_b` |
| 211 心血管内科 | 周亦宁 `demo_cardio_a` | 何景明 `demo_cardio_b` |
| 212 内分泌科 | 梁思齐 `demo_endo_a` | 苏晴 `demo_endo_b` |
| 213 皮肤科 | 陆婉清 `demo_derm_a` | 许嘉木 `demo_derm_b` |
| 214 耳鼻咽喉科 | 高远航 `demo_ent_a` | 蒋闻溪 `demo_ent_b` |
| 215 眼科 | 叶明澈 `demo_eye_a` | 邹书言 `demo_eye_b` |
| 216 口腔科 | 顾安然 `demo_dental_a` | 贺立新 `demo_dental_b` |
| 217 泌尿外科 | 冯子昊 `demo_uro_a` | 唐靖文 `demo_uro_b` |
| 218 妇科 | 沈舒雅 `demo_gyn_a` | 赵清禾 `demo_gyn_b` |
| 219 风湿免疫科 | 陈若琳 `demo_rheum_a` | 程致远 `demo_rheum_b` |
| 220 血液内科 | 姜予安 `demo_heme_a` | 段雨桐 `demo_heme_b` |

检验科、医学影像科和门诊药房保留为辅助部门。所有姓名均为虚构。旧账号的用户 ID、医生 ID、角色及既有订单关联保持不变。

## 如何维护

在已初始化基础演示账号且完成 V13 迁移的 MySQL 上操作。先备份数据库和凭据文件。新建本地环境的步骤见[数据库说明](../README.md)。

| 操作 | 仓库根目录执行的命令 |
| --- | --- |
| 首次安装或重新设置全体演示账号口令 | `python database/demo/showcase.py --set-password` |
| 只补排班、号源 | `python database/demo/showcase.py --refresh-slots` |
| 只读检查 | `python database/verify/check.py --demo` |

- 按提示输入约定的演示口令。脚本只对名单中的 39 个账号设置密码，每个账号单独加盐，并同步仓库外的 `demo_accounts.tsv`。修改密码后重新登录。共享口令仅用于封闭答辩环境，勿向公网开放。日常发布不会自动重设密码。
- 以北京时间计算，从次日起补 14 天，上午 08:00–12:00，下午 14:00–17:00。新班次每 15 分钟 1 个号，普通号、专家号、特需号读取库内价格。保留现有班次、预约、候补和停诊记录，跳过有冲突的时段和未发布的已有周计划。完整的 14 天共 476 个班次、6,664 个号，实际余号以挂号页为准。
- 云端负责人在测试机 `/opt/carelink/database/demo/showcase-v1` 下执行 `python3 showcase.py --yu-test --refresh-slots` 即可补号。首次导入或重置时将 `--refresh-slots` 改成 `--set-password`。云端目录包含本脚本、[科室名单](specialties.json)、[新增知识](extra-knowledge.sql)及[基础知识](../../backend/carelink-yu/src/main/resources/demo-knowledge.sql)。
- 100 条知识索引关联 17 个科室。每条保留 NHS 资料链接，标记为 `DEMO`，未经临床审核。仅供虚构病例演练，不能用于临床决策。新版导诊会匹配至少两个已确认的肯定症状，并结合在岗科室和医生生成候选。演示数据不能决定风险等级。旧版后端需升级后才能读取知识库。
