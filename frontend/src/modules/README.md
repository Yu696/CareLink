# 前端模块接入

[余组分工与页面原型](../../../docs/三组联合设计/12_余组前端分工与页面原型.md) · [页面类型](../shared/pages.ts) · [请求封装](../api.ts)

在本模块的 `routes.ts` 默认导出页面数组。公共路由会自动注册，不用改 main.ts。每个模块自行维护 views、types、api 和局部样式。只有可访问且 menu 为 true 的页面才显示在菜单。非账号页面必须指定角色，多个角色满足任一即可，后端仍须核验数据权限。

| 负责人 | 目录 | 首轮路径 | 菜单顺序 |
| --- | --- | --- | --- |
| 杨 | scheduling | /admin/scheduling、/admin/scheduling/settings | 10、20 |
| 杰 | registration | /registration、/orders、/orders/:registrationId、/patients、/messages、/clinic/visits | 患者端 3、4，医生端 30。其余由首页或业务页进入 |
| 刘 | staff | /admin/departments、/admin/doctors、/admin/nurses、/clinic/profile | 40～70 |
| 刘 | payment | /pay/:payOrderNo | 不加菜单，从订单或消息进入 |

例如 `src/modules/registration/routes.ts` 可以从这条路由开始。

```ts
import type { Page } from '../../shared/pages'

export default [
  {
    path: '/registration', title: '预约挂号', area: 'patient',
    roles: ['PATIENT'], menu: true, order: 3,
    component: () => import('./views/Registration.vue'),
  },
] satisfies Page[]
```

- 患者端使用 patient。医护端使用 staff，管理页限定 ADMIN，门诊列表允许 DOCTOR、ADMIN。手机底栏预留首页、导诊、挂号、我的挂号、我的。详情页和带参数的页面请省略 menu。
- 使用 `request<T>('GET', '/registration/schedules?...')`。普通超时 12 秒，导诊和排班解析 75 秒。第四个参数可传幂等键，第五个可传 timeout 和 signal。返回解包后的 data，业务码 202 表示已受理，继续查询任务。ApiError 暴露 code、traceId、status。文件下载用 downloadFile(id)。
- 在 setup 中调用 `usePatient()`，进入页面调用 refresh() 获取有效就诊人，使用 `shared/PatientPicker.vue`。其 change 事件触发时已经更新 patientId，业务页面需同步清空旧选择。新增就诊人后先 refresh()，再 select(patientId)。退出登录会清空内存。
- 导诊点击查看号源时，如已注册 /registration，将在 usePatient().source 写入推荐参数并跳转。杰取出后立即清空 source，核对 patientId 并按 departmentId、doctorId 筛选。R017 只传 patientId、scheduleId、slotId、sourceType、sourceId、selectionMode 和可选 recommendedDoctorId，换人或偏离推荐后清除来源。普通挂号省略导诊参数。未注册前使用现有导诊下单流程。
- 收银台用 `/pay/:payOrderNo?registrationId=…`。显示费用前按缴费单号重新查单。订单详情使用 /orders/:registrationId。所有长 ID 保持字符串。
- 公用样式见 [shell.css](../layouts/shell.css)，内容外层使用 cl-card，水平操作区使用 cl-actions。避免写全局同名样式。使用 390px 和桌面宽度检查。
