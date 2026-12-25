import type { Page } from '../../shared/pages'

export default [
  {
    path: '/admin/departments', title: '科室管理', area: 'staff', roles: ['ADMIN'],
    menu: true, order: 40, component: () => import('./views/DepartmentsView.vue'),
  },
  {
    path: '/admin/doctors', title: '医生管理', area: 'staff', roles: ['ADMIN'],
    menu: true, order: 50, component: () => import('./views/DoctorsView.vue'),
  },
  {
    path: '/admin/nurses', title: '护士管理', area: 'staff', roles: ['ADMIN'],
    menu: true, order: 60, component: () => import('./views/NursesView.vue'),
  },
  {
    path: '/clinic/profile', title: '医生档案', area: 'staff',
    roles: ['DOCTOR', 'EXAM_DOCTOR', 'PHARMACIST'],
    menu: true, order: 70, component: () => import('./views/DoctorProfileView.vue'),
  },
] satisfies Page[]
