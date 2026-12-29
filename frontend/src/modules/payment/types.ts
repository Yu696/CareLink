/** OP-06 / OP-07 / OP-10 返回的缴费单 Payment。 */
export interface PaymentItem {
  sourceId: string
  itemType: string
  itemName: string
  unitPrice: number
  quantity: number
  amount: number
}

export interface PaymentTransactionBrief {
  transactionNo: string
  channel: string
  status: string
  paidAt: string
}

export interface RefundBrief {
  refundNo: string
  refundAmount: number
  refundedAt: string
}

export interface Payment {
  selfPatient?: boolean
  checkInEnabled?: boolean
  payOrderNo: string
  bizType: string
  bizOrderNo: string
  title: string
  amount: number
  paidAmount: number
  refundedAmount: number
  status: string
  paidAt?: string
  closedAt?: string
  items: PaymentItem[]
  transaction?: PaymentTransactionBrief
  refund?: RefundBrief
}

/** 回查挂号单（R023）用于确认缴费成功后挂号状态是否已更新。 */
export interface RegistrationPaymentState {
  registrationId: string
  status: string
  payStatus: string
  payOrderNo?: string | null
  refundNo?: string | null
}

export type PaymentSummary = Pick<Payment, 'payOrderNo' | 'bizType' | 'bizOrderNo' | 'title' | 'amount' | 'status'> & { createdAt: string }

export const bizTypeLabels: Record<string, string> = {
  REGISTRATION: '挂号费',
  INPATIENT_SETTLEMENT: '住院结算',
  EXAM_ORDER: '检查检验',
  PRESCRIPTION: '处方药费',
}

export const bizTypeOptions = [
  { value: 'REGISTRATION', label: '挂号费' },
  { value: 'INPATIENT_SETTLEMENT', label: '住院结算' },
  { value: 'EXAM_ORDER', label: '检查检验' },
  { value: 'PRESCRIPTION', label: '处方药费' },
]

export const paymentStatusLabels: Record<string, string> = {
  PENDING_PAYMENT: '待缴费',
  PAID: '已支付',
  CLOSED: '已关闭',
  REFUNDED: '已退款',
}

export const itemTypeLabels: Record<string, string> = {
  REGISTRATION_FEE: '挂号费',
  BED_FEE: '床位费',
  CARE_FEE: '护理费',
  TREATMENT_FEE: '治疗费',
  OTHER: '其他',
  EXAM_FEE: '检查费',
  LAB_FEE: '检验费',
  DRUG_FEE: '药费',
}

export const transactionStatusLabels: Record<string, string> = {
  SUCCESS: '支付成功',
  REFUNDED: '已退款',
}

export const registrationStatusLabels: Record<string, string> = {
  PENDING_PAYMENT: '待缴费',
  RESERVED: '预约成功',
  CHECKED_IN: '已签到',
  VISITED: '已完成',
  CANCELLED: '已取消',
  SUSPENDED_CANCELLED: '停诊取消',
  NO_SHOW: '爽约',
}
