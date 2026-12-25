import type { Page } from '../../shared/pages'

/**
 * 排班模块页面（余组前端分工 · 杨）。
 * 由 shared/pages.ts 通过 import.meta.glob('../modules/*\/routes.ts') 自动注册，无需修改 main.ts。
 * 菜单顺序按 frontend/src/modules/README.md：/admin/scheduling 为 10，/admin/scheduling/settings 为 20；
 * 排班规则、批量导入不占菜单，从周排班页头“AI 生成”“导入排班”进入（携带 dept、week）。
 */
export default [
  {
    path: '/admin/scheduling',
    title: '周排班',
    area: 'staff',
    roles: ['ADMIN'],
    menu: true,
    order: 10,
    component: () => import('./views/WeekScheduleView.vue'),
  },
  {
    path: '/admin/scheduling/settings',
    title: '排班基础设置',
    area: 'staff',
    roles: ['ADMIN'],
    menu: true,
    order: 20,
    component: () => import('./views/SchedulingSettingsView.vue'),
  },
  {
    path: '/admin/scheduling/rules',
    title: '排班规则',
    area: 'staff',
    roles: ['ADMIN'],
    component: () => import('./views/ScheduleRulesView.vue'),
  },
  {
    path: '/admin/scheduling/imports',
    title: '批量导入',
    area: 'staff',
    roles: ['ADMIN'],
    component: () => import('./views/ScheduleImportsView.vue'),
  },
] satisfies Page[]
