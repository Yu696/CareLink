import { request } from '../../api'
import type { Payment } from './types'

/** OP-07 查单、OP-06 空正文模拟支付、OP-10 按业务单找回。 */
export const paymentApi = {
  detail: (payOrderNo: string) =>
    request<Payment>('GET', '/pay/orders/' + encodeURIComponent(payOrderNo)),
  pay: (payOrderNo: string) =>
    request<Payment>('POST', '/pay/orders/' + encodeURIComponent(payOrderNo) + '/pay'),
  findByBiz: (bizType: string, bizOrderNo: string) => {
    const query = new URLSearchParams({ bizType, bizOrderNo })
    return request<Payment>('GET', '/pay/orders/by-biz?' + query.toString())
  },
}

export const { detail: getPayment, pay: payPayment, findByBiz: findPaymentByBiz } = paymentApi
