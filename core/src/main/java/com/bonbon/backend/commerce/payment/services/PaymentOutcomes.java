package com.bonbon.backend.commerce.payment.services;

import java.util.UUID;

import com.bonbon.backend.commerce.order.events.PaymentConfirmed;
import com.bonbon.backend.commerce.order.services.OnlinePayments;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a confirmed bank transfer does to our records: the SePay webhook ends here, and every step is idempotent (pay-online.md).
 */
@Component
class PaymentOutcomes {

    private static final Logger log = LoggerFactory.getLogger(PaymentOutcomes.class);

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final OnlinePayments payments;

    PaymentOutcomes(JdbcClient jdbc, ApplicationEventPublisher events, OnlinePayments payments) {
        this.jdbc = jdbc;
        this.events = events;
        this.payments = payments;
    }

    /** The attempt and its payment, locked so a duplicate IPN and the reconciliation job cannot both act. */
    record Target(UUID attemptId, UUID paymentId, UUID orderId, int amount, String attemptStatus) {
    }

    @Transactional
    public java.util.Optional<Target> lock(String providerOrderId) {
        return jdbc.sql("""
                select a.id as attempt_id, p.id as payment_id, p.order_id, p.amount, a.status
                from payment_attempts a join payments p on p.id = a.payment_id
                where a.provider_order_id = :po for update of a""")
                .param("po", providerOrderId)
                .query((rs, n) -> new Target(rs.getObject("attempt_id", UUID.class), rs.getObject("payment_id", UUID.class),
                        rs.getObject("order_id", UUID.class), rs.getInt("amount"), rs.getString("status")))
                .optional();
    }

    /** The newest attempt of the order with this number, locked; empty when the order has no bank-transfer payment. */
    @Transactional
    public java.util.Optional<Target> lockByOrderNumber(long orderNumber) {
        return jdbc.sql("""
                select a.id as attempt_id, p.id as payment_id, p.order_id, p.amount, a.status
                from payment_attempts a join payments p on p.id = a.payment_id
                where p.order_number = :n and p.method = 'ONLINE' order by a.attempt_no desc limit 1 for update of a""")
                .param("n", orderNumber)
                .query((rs, n) -> new Target(rs.getObject("attempt_id", UUID.class), rs.getObject("payment_id", UUID.class),
                        rs.getObject("order_id", UUID.class), rs.getInt("amount"), rs.getString("status")))
                .optional();
    }

    /** The money arrived: marks the attempt and its payment paid; true when this call changed something. Idempotent. */
    @Transactional
    public boolean apply(Target target, long bankTransactionId) {
        return succeed(target, 0, bankTransactionId, "BANK_TRANSFER");
    }

    private boolean succeed(Target target, int resultCode, long transId, String payType) {
        // PENDING and EXPIRED may still become SUCCESS: an expired link that was paid anyway is money that arrived.
        int marked = jdbc.sql("""
                update payment_attempts set status = 'SUCCESS', result_code = :code, provider_trans_id = :trans, pay_type = :type,
                       updated_at = now() where id = :id and status in ('PENDING', 'EXPIRED')""")
                .param("code", resultCode).param("trans", transId).param("type", payType).param("id", target.attemptId()).update();
        if (marked == 0) {
            return false;
        }
        int paid = jdbc.sql("""
                update payments set status = 'SUCCESS', updated_at = now()
                where id = :p and status in ('PENDING', 'FAILED')""")
                .param("p", target.paymentId()).update();
        if (paid > 0) {
            events.publishEvent(new PaymentConfirmed(target.orderId(), target.paymentId(), target.amount()));
        } else {
            // A second attempt of an already paid order also went through: the customer paid twice.
            log.error("Payment {} was paid again by attempt {}; refund queued", target.paymentId(), target.attemptId());
            payments.requestLateRefund(target.paymentId());
        }
        return true;
    }
}
