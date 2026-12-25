import { request } from '../../api'
import type {
  AffiliationInput, Department, DepartmentQuery, DepartmentSave, DoctorCreate,
  DoctorDepartmentResult, DoctorQuery, DoctorSave, DoctorView, NurseCreate, NurseQuery,
  NurseSave, NurseView, PageResult, StaffAccount,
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
 * 科室与医生查询封装（DEPT-01/02、DOC-01/02/07）。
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
  // DEPT-03 ~ DEPT-05
  createDepartment: (input: DepartmentSave) => request<Department>('POST', '/departments', input),
  updateDepartment: (departmentId: string, input: DepartmentSave) =>
    request<Department>('PUT', '/departments/' + encodeURIComponent(departmentId), input),
  setDepartmentStatus: (departmentId: string, status: string) =>
    request<{ departmentId: string; status: string }>('PATCH',
      '/departments/' + encodeURIComponent(departmentId) + '/status', { status }),

  listDoctors: (params: DoctorQuery = {}) =>
    request<PageResult<DoctorView>>('GET', '/doctors' + qs({ ...params })),
  getDoctor: (doctorId: string) =>
    request<DoctorView>('GET', '/doctors/' + encodeURIComponent(doctorId)),
  getMyDoctor: () => request<DoctorView>('GET', '/doctors/me'),
  // DOC-03 ~ DOC-06
  createDoctor: (input: DoctorCreate) => request<DoctorView>('POST', '/doctors', input),
  updateDoctor: (doctorId: string, input: DoctorSave) =>
    request<DoctorView>('PUT', '/doctors/' + encodeURIComponent(doctorId), input),
  setDoctorStatus: (doctorId: string, status: string) =>
    request<{ doctorId: string; status: string }>('PATCH',
      '/doctors/' + encodeURIComponent(doctorId) + '/status', { status }),
  updateDoctorDepartments: (doctorId: string, input: AffiliationInput) =>
    request<DoctorDepartmentResult>('PUT',
      '/doctors/' + encodeURIComponent(doctorId) + '/departments', input),

  // NUR-01 ~ NUR-05
  listNurses: (params: NurseQuery = {}) =>
    request<PageResult<NurseView>>('GET', '/nurses' + qs({ ...params })),
  getNurse: (nurseId: string) =>
    request<NurseView>('GET', '/nurses/' + encodeURIComponent(nurseId)),
  createNurse: (input: NurseCreate) => request<NurseView>('POST', '/nurses', input),
  updateNurse: (nurseId: string, input: NurseSave) =>
    request<NurseView>('PUT', '/nurses/' + encodeURIComponent(nurseId), input),
  setNurseStatus: (nurseId: string, status: string) =>
    request<{ nurseId: string; status: string }>('PATCH',
      '/nurses/' + encodeURIComponent(nurseId) + '/status', { status }),

  /** 复用 USER-01 查询启用账号，供新建医生/护士档案时关联职工账号（只读）。 */
  searchAccounts: (params: { keyword?: string; roleCode?: string; page?: number; size?: number } = {}) =>
    request<PageResult<StaffAccount>>('GET', '/users' + qs({ status: 'ENABLED', page: 1, size: 20, ...params })),
}

export const {
  listDepartments, listEnabledDepartments, getDepartment,
  createDepartment, updateDepartment, setDepartmentStatus,
  listDoctors, getDoctor, getMyDoctor,
  createDoctor, updateDoctor, setDoctorStatus, updateDoctorDepartments,
  listNurses, getNurse, createNurse, updateNurse, setNurseStatus,
  searchAccounts,
} = staffApi
