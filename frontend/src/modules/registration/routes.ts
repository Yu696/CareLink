import type { Page } from '../../shared/pages'

export default [
  {
    path: '/registration', title: '预约挂号', area: 'patient', roles: ['PATIENT'],
    menu: true, order: 3, component: () => import('./views/RegistrationView.vue'),
  },
  {
    path: '/orders', title: '我的挂号', area: 'patient', roles: ['PATIENT'],
    menu: true, order: 4, component: () => import('./views/OrdersView.vue'),
  },
  {
    path: '/orders/:registrationId', title: '挂号详情', area: 'patient', roles: ['PATIENT'],
    component: () => import('./views/OrderDetailView.vue'),
  },
  {
    path: '/patients', title: '就诊人', area: 'patient', roles: ['PATIENT'],
    component: () => import('./views/PatientsView.vue'),
  },
  {
    path: '/waitlist', title: '我的候补', area: 'patient', roles: ['PATIENT'],
    component: () => import('./views/WaitlistView.vue'),
  },
  {
    path: '/messages', title: '消息中心', area: 'patient', roles: ['PATIENT', 'DOCTOR', 'ADMIN'],
    component: () => import('./views/MessagesView.vue'),
  },
  {
    path: '/clinic/visits', title: '门诊列表', area: 'staff', roles: ['DOCTOR', 'ADMIN'],
    menu: true, order: 30, component: () => import('./views/ClinicVisitsView.vue'),
  },
  {
    path: '/admin/patient-relations', title: '关系审核', area: 'staff', roles: ['ADMIN'],
    menu: true, order: 85, component: () => import('./views/RelationReviewView.vue'),
  },
] satisfies Page[]
