import type { Page } from '../../shared/pages'

export default [
  {
    path: '/pay/:payOrderNo', title: '收银台', area: 'patient', roles: ['PATIENT'],
    component: () => import('./views/CashierView.vue'),
  },
] satisfies Page[]
