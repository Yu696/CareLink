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

/** DEPT-03 / DEPT-04 科室保存入参。 */
export interface DepartmentSave {
  departmentCode: string
  departmentName: string
  parentId?: string | null
  description?: string | null
  serviceScope?: string | null
  keywords?: string[]
  location?: string | null
  phone?: string | null
  sortOrder?: number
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

/** DOC-03 / DOC-04 医生资料字段。 */
export interface DoctorSave {
  employeeNo: string
  gender: string
  title?: string | null
  specialty?: string | null
  specialtyTags?: string[]
  introduction?: string | null
}

/** DOC-03 新建医生档案（含执业关系与门诊开关）。 */
export interface DoctorCreate extends DoctorSave {
  userId: string
  departmentIds: string[]
  primaryDepartmentId: string
  outpatientDepartmentIds?: string[]
}

/** DOC-06 整体更新执业关系与门诊开关。 */
export interface AffiliationInput {
  departmentIds: string[]
  primaryDepartmentId: string
  outpatientDepartmentIds?: string[]
}

export interface DoctorDepartmentResult {
  doctorId: string
  departments: DoctorDepartment[]
}

/** NUR-01 / NUR-02 护士档案视图。 */
export interface NurseView {
  nurseId: string
  userId: string
  nurseName?: string | null
  employeeNo: string
  departmentId: string
  departmentName?: string | null
  gender: string
  nurseType: string
  title?: string | null
  status: string
}

/** NUR-03 / NUR-04 护士资料字段。 */
export interface NurseSave {
  employeeNo: string
  departmentId: string
  gender: string
  nurseType: string
  title?: string | null
}

/** NUR-03 新建护士档案。 */
export interface NurseCreate extends NurseSave {
  userId: string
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

export interface NurseQuery {
  departmentId?: string
  keyword?: string
  nurseType?: string
  status?: string
  page?: number
  size?: number
}

/** USER 账号查询返回项，用于新建医生/护士档案时关联职工账号。 */
export interface StaffAccount {
  userId: string
  username: string
  realName?: string | null
  roles: string[]
  status: string
}
