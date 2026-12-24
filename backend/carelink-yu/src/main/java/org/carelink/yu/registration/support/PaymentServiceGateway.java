package org.carelink.yu.registration.support;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.payment.PaymentService;
import org.springframework.stereotype.Component;

/** 以刘的 PaymentService 真实实现 PAY-01 / PAY-03 / PAY-04。 */
@Component
@RequiredArgsConstructor
public class PaymentServiceGateway implements PaymentGateway {
    private final PaymentService paymentService;

    @Override
    public Created createOrder(CreateCommand command) {
        List<PaymentService.PaymentItemCreate> items = command.items().stream()
                .map(i -> new PaymentService.PaymentItemCreate(i.sourceId(), i.itemType(), i.itemName(),
                        i.unitPrice(), i.quantity(), i.amount()))
                .toList();
        var create = new PaymentService.PaymentCreate(command.bizType(), command.bizOrderNo(),
                command.userId(), command.patientId(), command.title(), command.amount(), items);
        var vo = paymentService.createOrder(create, command.userId());
        return new Created(vo.payOrderNo(), vo.bizType(), vo.bizOrderNo(), vo.amount(), vo.status());
    }

    @Override
    public Closed closeUnpaid(String payOrderNo, String bizType, String bizOrderNo, Long actorUserId) {
        var vo = paymentService.closeUnpaid(payOrderNo, bizType, bizOrderNo, actorUserId);
        return new Closed(vo.payOrderNo(), vo.status(), vo.closedAt());
    }

    @Override
    public Refunded refundFull(String payOrderNo, String bizType, String bizOrderNo,
                               String reasonCode, String reason, Long actorUserId) {
        var vo = paymentService.refundFull(payOrderNo, bizType, bizOrderNo, reasonCode, reason, actorUserId);
        return new Refunded(vo.refundNo(), vo.payOrderNo(), vo.refundAmount(), vo.refundedAt(), vo.status());
    }
}
