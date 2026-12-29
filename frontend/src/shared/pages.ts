import type { RouteRecordRaw } from 'vue-router'

export type Area = 'patient' | 'staff' | 'account'
export interface Page {
  path: string
  title: string
  area: Area
  roles: string[]
  component: NonNullable<RouteRecordRaw['component']>
  menu?: boolean
  order?: number
}

const account = () => import('../Account.vue')
const core: Page[] = [
  { path: '/', title: '个人信息', area: 'account', roles: [], component: account, menu: true },
  { path: '/password', title: '修改密码', area: 'account', roles: [], component: account, menu: true },
  { path: '/home', title: '首页', area: 'patient', roles: ['PATIENT'], component: () => import('../Home.vue'), menu: true, order: 1 },
  { path: '/triage', title: '智能导诊', area: 'patient', roles: ['PATIENT'], component: () => import('../TriageDesk.vue'), menu: true, order: 2 },
  { path: '/users', title: '账号管理', area: 'staff', roles: ['ADMIN'], component: () => import('../UserAdmin.vue'), menu: true, order: 80 },
  { path: '/roles', title: '角色目录', area: 'staff', roles: ['ADMIN'], component: account, menu: true, order: 90 },
]
const modules = import.meta.glob<Page[]>('../modules/*/routes.ts', { eager: true, import: 'default' })
export const pages = [...core, ...Object.values(modules).flat()].sort((a,b) => (a.order ?? 100) - (b.order ?? 100))
const paths = new Set(['/login','/register','/workspaces'])
for (const page of pages) {
  if (paths.has(page.path) || !page.path.startsWith('/') || (page.area !== 'account' && !page.roles?.length))
    throw new Error('页面路径重复或未声明权限 ' + page.path)
  paths.add(page.path)
}
export function allowed(page: Page, roles: string[]) {
  return !page.roles.length || page.roles.some(role => roles.includes(role))
}
export function canOpen(path: string, roles: string[]) {
  return pages.some(p => p.path === path && allowed(p, roles))
}
export function landing(roles: string[]) {
  if (roles.some(role => ['DOCTOR','EXAM_DOCTOR','PHARMACIST','NURSE','QC_OFFICER'].includes(role))) {
    return '/workspaces'
  }
  return localLanding(roles)
}
export function localLanding(roles: string[]) {
  if (roles.includes('PATIENT')) return '/home'
  const target = roles.includes('ADMIN') ? '/admin/scheduling' : '/clinic/visits'
  return canOpen(target, roles) ? target : '/'
}
