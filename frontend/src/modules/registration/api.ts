import { request } from '../../api'
import type {
  CancelView, CreatedOrder, DepartmentOption, Notice, OfferView, OrderView, PageResult,
  PatientCreatePayload, PatientCreated, PatientEditPayload, PatientView, ReadResult,
  RelationResult, RelationView, RescheduleView, WaitAuditView, WaitView,
} from './types'

function qs(params: Record<string, string | number | boolean | undefined | null>): string {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') query.set(key, String(value))
  }
  const text = query.toString()
  return text ? '?' + text : ''
}

export const registrationApi = {
  // PAT-01 ~ PAT-08
  listRelations: (view?: string, status?: string) =>
    request<RelationView[]>('GET', '/patients' + qs({ view, status })),
  getPatient: (patientId: string) => request<PatientView>('GET', '/patients/' + patientId),
  createPatient: (payload: PatientCreatePayload) => request<PatientCreated>('POST', '/patients', payload),
  updatePatient: (patientId: string, payload: PatientEditPayload) =>
    request<PatientView>('PUT', '/patients/' + patientId, payload),
  revokeRelation: (patientId: string, relationId?: string) =>
    request<null>('DELETE', '/patients/' + patientId + '/relation' + qs({ relationId })),
  setDefaultPatient: (patientId: string) =>
    request<{ patientId: string; isDefault: boolean }>('PATCH', '/patients/' + patientId + '/default'),
  bindPatient: (patientNo: string, relationType: string) =>
    request<RelationResult>('POST', '/patients/bind', { patientNo, relationType }),
  confirmRelation: (relationId: string, approved: boolean) =>
    request<RelationResult>('POST', '/patients/relations/' + relationId + '/confirm', { approved }),

  // DEPT-01
  listDepartments: () => request<DepartmentOption[]>('GET', '/departments?status=ENABLED'),

  // R009 ~ R010
  listOffers: (params: Record<string, string | number | boolean | undefined | null>) =>
    request<PageResult<OfferView>>('GET', '/registration/schedules' + qs(params)),
  getOffer: (scheduleId: string) =>
    request<OfferView>('GET', '/registration/schedules/' + scheduleId),

  // R017 ~ R024
  createOrder: (payload: unknown, key: string) =>
    request<CreatedOrder>('POST', '/registration/orders', payload, key),
  cancelOrder: (registrationId: string, reason?: string) =>
    request<CancelView>('POST', '/registration/orders/' + registrationId + '/cancel', { reason }),
  rescheduleOrder: (registrationId: string, payload: unknown, key: string) =>
    request<RescheduleView>('POST', '/registration/orders/' + registrationId + '/reschedule', payload, key),
  checkIn: (registrationId: string) =>
    request<OrderView>('POST', '/registration/orders/' + registrationId + '/check-in'),
  visitComplete: (registrationId: string) =>
    request<OrderView>('POST', '/registration/orders/' + registrationId + '/visit-complete'),
  noShow: (registrationId: string) =>
    request<OrderView>('POST', '/registration/orders/' + registrationId + '/no-show'),
  getOrder: (registrationId: string) =>
    request<OrderView>('GET', '/registration/orders/' + registrationId),
  listOrders: (params: Record<string, string | number | boolean | undefined | null>) =>
    request<PageResult<OrderView>>('GET', '/registration/orders' + qs(params)),

  // R029 ~ R033
  applyWaitlist: (payload: { patientId: string; scheduleId: string; targetSlotId?: string; type: string; remark?: string }) =>
    request<WaitView>('POST', '/registration/waitlist', payload),
  cancelWaitlist: (waitlistId: string) =>
    request<WaitView>('DELETE', '/registration/waitlist/' + waitlistId),
  listWaitlist: (params: Record<string, string | number | boolean | undefined | null>) =>
    request<PageResult<WaitView>>('GET', '/registration/waitlist' + qs(params)),
  acceptWaitlist: (waitlistId: string) =>
    request<CreatedOrder>('POST', '/registration/waitlist/' + waitlistId + '/accept'),
  auditWaitlist: (waitlistId: string, payload: { approved: boolean; assignedSlotId?: string; reason?: string }) =>
    request<WaitAuditView>('POST', '/registration/waitlist/' + waitlistId + '/audit', payload),

  // MSG-01 ~ MSG-04
  listNotifications: (params: Record<string, string | number | boolean | undefined | null>) =>
    request<PageResult<Notice>>('GET', '/notifications' + qs(params)),
  unreadCount: () => request<{ unreadCount: number }>('GET', '/notifications/unread-count'),
  markRead: (notificationId: string) =>
    request<ReadResult>('PATCH', '/notifications/' + notificationId + '/read'),
  readAll: () => request<{ updatedCount: number }>('PATCH', '/notifications/read-all'),
}
