import { request } from '../../api'
import type {
  Department, DepartmentQuery, DoctorQuery, DoctorView, PageResult,
} from './types'

function qs(params: Record<string, string | number | boolean | undefined | null>): string {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') query.set(key, String(value))
  }
  const text = query.toString()
  return text ? '?' + text : ''
}

/**
 * 科室与医生查询封装（DEPT-01 / DEPT-02 / DOC-01 / DOC-02 / DOC-07）。
 * 杨的排班页面复用科室列表和医生列表；杰的挂号页面复用科室列表与医生查询。
 * 选中医生是否具备本科室门诊资格以接口返回的 departments[].outpatientEnabled 及后端校验为准。
 */
export const staffApi = {
  listDepartments: (params: DepartmentQuery = {}) =>
    request<Department[]>('GET', '/departments' + qs({ ...params })),
  listEnabledDepartments: () =>
    request<Department[]>('GET', '/departments?status=ENABLED'),
  getDepartment: (departmentId: string) =>
    request<Department>('GET', '/departments/' + encodeURIComponent(departmentId)),

  listDoctors: (params: DoctorQuery = {}) =>
    request<PageResult<DoctorView>>('GET', '/doctors' + qs({ ...params })),
  getDoctor: (doctorId: string) =>
    request<DoctorView>('GET', '/doctors/' + encodeURIComponent(doctorId)),
  getMyDoctor: () => request<DoctorView>('GET', '/doctors/me'),
}

export const {
  listDepartments,
  listEnabledDepartments,
  getDepartment,
  listDoctors,
  getDoctor,
  getMyDoctor,
} = staffApi
