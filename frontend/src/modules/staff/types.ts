export interface PageResult<T> {
  items: T[]
  page: number
  size: number
  total: number
}

/** DEPT-01 / DEPT-02 科室。 */
export interface Department {
  departmentId: string
  departmentCode: string
  departmentName: string
  parentId?: string | null
  description?: string | null
  serviceScope?: string | null
  keywords: string[]
  location?: string | null
  phone?: string | null
  sortOrder: number
  status: string
}

/** DOC-01 / DOC-02 / DOC-07 医生在科室中的执业关系与门诊开关。 */
export interface DoctorDepartment {
  departmentId: string
  departmentName: string
  isPrimary: boolean
  outpatientEnabled: boolean
}

/**
 * DOC-01 / DOC-02 / DOC-07 医生视图。
 * userId、employeeNo、gender 仅管理员与医生本人可见，其他账号查询时后端不返回。
 */
export interface DoctorView {
  doctorId: string
  doctorName?: string | null
  avatar?: string | null
  title?: string | null
  specialty?: string | null
  specialtyTags: string[]
  introduction?: string | null
  status: string
  departments: DoctorDepartment[]
  userId?: string
  employeeNo?: string
  gender?: string
}

export interface DepartmentQuery {
  parentId?: string
  keyword?: string
  status?: string
}

export interface DoctorQuery {
  departmentId?: string
  keyword?: string
  status?: string
  roleCode?: string
  outpatientOnly?: boolean
  page?: number
  size?: number
}
