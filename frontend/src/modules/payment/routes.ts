import type { Page } from '../../shared/pages'

export default [
  {
    path: '/payments', title: '缴费中心', area: 'patient', roles: ['PATIENT'], menu: true, order: 5,
    component: () => import('./views/PaymentCenterView.vue'),
  },
  {
    path: '/pay/:payOrderNo', title: '收银台', area: 'patient', roles: ['PATIENT'],
    component: () => import('./views/CashierView.vue'),
  },
] satisfies Page[]
