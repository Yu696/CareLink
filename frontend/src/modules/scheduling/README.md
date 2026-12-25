# 排班模块前端（余组前端分工 · 杨）

对应 `docs/三组联合设计/12_余组前端分工与页面原型.md` 中杨负责的 `frontend/src/modules/scheduling/`。

## 页面与路由

| 路由 | 视图 | 优先级 | 接口 |
| --- | --- | --- | --- |
| `/admin/scheduling` | `views/WeekScheduleView.vue` 周排班 | P0 | S015～S018、S020、S022～S029、S039 |
| `/admin/scheduling/settings` | `views/SchedulingSettingsView.vue` 排班基础设置（页签 `?tab=levels\|rooms\|shifts`） | P0 | LEVEL-01～05、S001～S008 |
| `/admin/scheduling/rules` | `views/ScheduleRulesView.vue` 排班规则与 AI 生成 | P1 | S009～S014、S017、S021、S031 |
| `/admin/scheduling/imports` | `views/ScheduleImportsView.vue` 批量导入 | P1 | S032、S033、S035、S037、S038 |

支持从周排班带着 `?dept=<departmentId>&week=<ISO周>` 进入规则页与导入页；生成或导入成功后可跳回周排班同一科室与周次。刷新页面会从 URL 恢复科室、周次与（导入页的）importId。

## 公共入口接入（已完成）

`routes.ts` 默认导出 `Page[]`，由 [shared/pages.ts](../../shared/pages.ts) 自动注册（`import.meta.glob('../modules/*/routes.ts')`），无需修改 `main.ts`：

- `/admin/scheduling` 周排班：staff / ADMIN，菜单顺序 10；
- `/admin/scheduling/settings` 排班基础设置：staff / ADMIN，菜单顺序 20；
- `/admin/scheduling/rules` 排班规则、`/admin/scheduling/imports` 批量导入：staff / ADMIN，不占菜单，分别从周排班页头“AI 生成”“导入排班”进入（携带 `dept`、`week`）。

页面只渲染内容，由公共 `layouts/Shell.vue` 提供管理端侧栏、顶栏与权限守卫；所有样式使用 `.sch-` 前缀，仅作用于本模块，不修改全局 `style.css`。

## 文件说明

- `routes.ts`：默认导出 `Page[]`，由 `shared/pages.ts` 自动注册。
- `api.ts`：复用 shared `api.ts` 的 `http` 实例（`/api/v1` 前缀、登录态注入）与 `expireSession`（401 会话失效处理）；模块内处理业务码 200/202、保留 `code`/`data`/`traceId`（发布冲突定位需要 `data` 中的班次 ID）、`Idempotency-Key`、FormData 上传、二进制下载，以及 AI 解析 / 上传 / 导入的独立超时。
- `types.ts`：与后端 `schedule/dto`、`medicalstaff` 视图一致的 TypeScript 类型（Long ID 均为字符串）。
- `helpers.ts`：ISO 周计算、Asia/Shanghai 时间格式化、状态文案与色调、冲突 ID 提取。
- `components/`：`SchDrawer`（右侧抽屉）、`SchModal`（确认弹窗）、`SchTag`、`SchSkeleton`。
- `views/`：四个页面。
- `index.ts`：模块聚合导出（页面数组、接口封装、类型）。

## 联调与交接要点

- **Idempotency-Key**：S011、S014、S017、S021、S033、S038 均通过 `createIdempotencyGuard()` 生成；同一次提交重试复用，换内容或成功后换新键。
- **版本号**：S012、S013、S021～S023、S026、S029、S039 使用各自对象的 version；409 时页面提示刷新并重新拉取最新数据。
- **202 与任务轮询**：S021 返回业务码 202 的 Task，S031 每 1 秒轮询，组件卸载或切换规则时停止；成功后可跳回周排班。
- **发布复核失败**：S022 失败时展示错误消息，并根据 `data.scheduleId` / `data.conflictScheduleId` 在日历中高亮、滚动定位到冲突班次；号别价格变化时提示重新选择号别确认快照。
- **停约/停诊/下架**：S029 只停新约、可恢复；S039、S023 需填写 1～255 字原因并二次确认，展示受影响预约/候补数量，不直接在本模块退款。
- **科室与医生查询**：复用刘的 DEPT-01（`GET /api/v1/departments`）与 DOC-01（`GET /api/v1/doctors?departmentId=&outpatientOnly=true&status=ACTIVE`）；待刘提供统一查询封装后替换 `api.ts` 中的 `lookupApi` 即可。
- **模拟数据**：未使用模拟数据，全部按真实响应结构调用后端接口；本地无数据时显示空状态与下一步入口。

## 自测结果（2026-12-25，本地演示后端 + 浏览器自动化）

- `npm run build`：`vue-tsc --noEmit && vite build` 通过。
- 基础设置（LEVEL-01～05、S001～008）：三页签切换与 URL 参数、号别/诊室/班次新增编辑校验、重复编码提示、启停确认与状态筛选、空态与移动端表格内滚动 —— 通过。
- 周排班（S015～018、S020、S022～029、S039）：新建周计划 → 手排/编辑/删除班次 → 同时段冲突拒绝（44008）→ 发布 → 时段停约/恢复 → 单班停诊（展示影响数）→ 整周下架 → 新建修订草稿并删除（回到空态）—— 通过；发布冲突支持按错误数据高亮并定位班次。
- 排班规则（S009～014、S017、S021、S031）：规则新增/编辑/启停、同周重名拦截、解析成功展示结构化结果、解析失败展示 parseMessage、编辑或重解析后清除旧任务、生成草稿（202 + 轮询）、已有草稿覆盖确认、跳转周排班 —— 通过。
- 批量导入（S032、S033、S035、S037、S038）：模板下载、扩展名校验、逐行错误预览、修正重传、确认导入整体替换、已发布周计划拦截、按周计划恢复本次会话导入记录 —— 通过。
- 发布→患者查号联调：管理员发布班次后，患者端共用预约挂号页（R009）可查到同一医生、日期、时段与费用（16 个 15 分钟时段，普通号 ¥10.00），并可展开时段选中；`frontend/tests/scheduling.spec.ts` 4 条 e2e 覆盖基础设置、周排班全流程、R009 联调与 390px 适配 —— 全部通过。
- 已知边界：号别标准价变化触发 S022 复核失败（需人工确认价格后发布）的提示逻辑已按错误消息与 `data` 实现，联调阶段建议再走一遍真实改价场景。
