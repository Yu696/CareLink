package com.carelink.li.port;

import com.carelink.li.dto.PaymentCloseRequest;
import com.carelink.li.dto.PaymentCloseResult;
import com.carelink.li.dto.PaymentCreateRequest;
import com.carelink.li.dto.PaymentCreateResult;
import com.carelink.li.dto.PaymentOrderView;
import com.carelink.li.dto.PaymentRefundRequest;
import com.carelink.li.dto.PaymentRefundResult;

/**
 * 余组公共缴费 PAY-C01～PAY-C04 适配端口（/internal/v1/pay/...）。
 * <p>李组不建支付主表，所有支付/退款/关单事实以余组为准；写接口都携带 Idempotency-Key。</p>
 */
public interface PaymentPort {

    /** PAY-C01 创建药费单。相同 (bizType,bizOrderNo) 与内容返回原单，内容变化 409。 */
    PaymentCreateResult createOrder(PaymentCreateRequest request, String idempotencyKey);

    /** PAY-C02 按缴费单号查询，返回来源业务、金额、已付、已退、状态。 */
    PaymentOrderView getOrder(String payOrderNo);

    /** PAY-C03 整单退款（缺药 OUT_OF_STOCK）。 */
    PaymentRefundResult refund(PaymentRefundRequest request, String idempotencyKey);

    /** PAY-C04 未付款关闭。 */
    PaymentCloseResult closeOrder(PaymentCloseRequest request, String idempotencyKey);
}
