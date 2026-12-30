export interface RelationView {
  relationId: string
  relationType: string
  status: string
  isDefault: boolean
  patientId?: string | null
  patientNo?: string | null
  patientName?: string | null
  applicantUserId?: string | null
  applicantName?: string | null
  createTime?: string | null
}

export interface PatientView {
  patientId: string
  patientNo: string
  patientName: string
  gender: string
  birthDate?: string | null
  phone?: string | null
  insuranceType?: string | null
  address?: string | null
  emergencyContact?: string | null
  emergencyPhone?: string | null
}

export interface PatientCreated {
  patientId: string
  patientNo: string
  relationId: string
  status: string
}

export interface RelationResult {
  relationId: string
  status: string
  verifiedAt?: string | null
}

export interface PatientCreatePayload {
  patientName: string
  gender: string
  birthDate?: string
  idCard?: string
  phone?: string
  address?: string
  emergencyContact?: string
  emergencyPhone?: string
  insuranceType?: string
  relationType: string
  userId?: string
}

export interface PatientEditPayload {
  phone?: string
  address?: string
  emergencyContact?: string
  emergencyPhone?: string
  insuranceType?: string
  patientName?: string
  birthDate?: string
  gender?: string
}

export interface DepartmentOption {
  departmentId: string
  departmentCode?: string
  departmentName: string
  status?: string
}

export interface SlotView {
  slotId: string
  startTime: string
  endTime: string
  remainingCount: number
  available: boolean
}

export interface OfferView {
  scheduleId: string
  departmentId: string
  departmentName: string
  doctorId: string
  doctorName: string
  doctorTitle?: string | null
  roomName: string
  workDate: string
  shiftPeriodId: string
  shiftPeriodName: string
  registrationLevelId: string
  registrationLevelName: string
  registrationFee: number
  slots: SlotView[]
}

export interface PageResult<T> {
  items: T[]
  page: number
  size: number
  total: number
}

export interface CreatedOrder {
  registrationId: string
  orderNo: string
  scheduleId: string
  slotId: string
  startTime: string
  endTime: string
  queueNo: number
  registrationFee: number
  payOrderNo: string
  status: string
  payStatus: string
}

export interface OrderView extends CreatedOrder {
  patientId: string
  patientName: string
  doctorId: string
  doctorName: string
  departmentId: string
  departmentName: string
  roomName: string
  visitDate: string
  registrationLevelName: string
  sourceType: string
  sourceId?: string | null
  selectionMode?: string | null
  previousOrderId?: string | null
  refundNo?: string | null
  paidAt?: string | null
  refundedAt?: string | null
  checkedInAt?: string | null
  visitFinishedAt?: string | null
  cancelledAt?: string | null
  cancelReason?: string | null
}

export interface CancelView {
  registrationId: string
  status: string
  payStatus: string
  refundNo?: string | null
  refundAmount?: number | null
}

export interface RescheduleView {
  oldRegistrationId: string
  oldStatus: string
  refundNo?: string | null
  newRegistration: CreatedOrder
}

export interface CreateOrderPayload {
  patientId: string
  scheduleId: string
  slotId: string
  sourceType?: string
  sourceId?: string
  selectionMode?: string
  recommendedDoctorId?: string
}

export interface WaitView {
  waitlistId: string
  waitNo: string
  patientId: string
  scheduleId: string
  targetSlotId?: string | null
  assignedSlotId?: string | null
  type: string
  status: string
  notifiedAt?: string | null
  expiresAt?: string | null
  convertedRegistrationId?: string | null
  rejectReason?: string | null
}

export interface WaitAuditView {
  wait: WaitView
  registration?: CreatedOrder | null
}

export interface Notice {
  notificationId: string
  title: string
  content: string
  messageType: string
  bizType: string
  bizId?: string | null
  isRead: boolean
  readTime?: string | null
  createTime?: string | null
  payOrderNo?: string | null
}

export interface ReadResult {
  notificationId: string
  isRead: boolean
  readTime?: string | null
}

export interface BookingOrigin {
  patientId: string
  resultId: string
  departmentId: string
  departmentName?: string
  doctorId?: string
  doctorName?: string
  selectionMode: 'DEPARTMENT' | 'DOCTOR'
}
