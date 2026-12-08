package com.bonbon.backend.commerce.payment.services;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.commerce.order.services.OnlinePayments;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The payments row of every order and the bank-transfer attempt of the online ones (pay-online.md, pay-cod.md). An online order is
 * paid by transfer to Bonbon's own account; the attempt row holds its deadline and its outcome, the details the customer sees come
 * from {@link PlatformBankAccount}.
 */
@Service
class PaymentService implements OnlinePayments {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final JdbcClient jdbc;
    private final PlatformBankAccount bank;
    private final PaymentRefunds refunds;

    PaymentService(JdbcClient jdbc, PlatformBankAccount bank, PaymentRefunds refunds) {
        this.jdbc = jdbc;
        this.bank = bank;
        this.refunds = refunds;
    }

    @Override
    public void recordCashOnDelivery(UUID orderId, long orderNumber, UUID customerId, int amount) {
        jdbc.sql("""
                insert into payments (order_id, order_number, customer_id, method, amount) values (:o, :n, :c, 'COD', :a)
                on conflict (order_id) do nothing""")
                .param("o", orderId).param("n", orderNumber).param("c", customerId).param("a", amount).update();
    }

    @Override
    public void cashCollected(UUID orderId) {
        jdbc.sql("update payments set status = 'SUCCESS', updated_at = now() where order_id = :o and method = 'COD' and status = 'PENDING'")
                .param("o", orderId).update();
    }

    @Override
    public void orderClosed(UUID orderId) {
        int closed = jdbc.sql("update payments set status = 'FAILED', updated_at = now() where order_id = :o and status = 'PENDING'")
                .param("o", orderId).update();
        if (closed > 0) {
            jdbc.sql("""
                    update payment_attempts set status = 'EXPIRED', updated_at = now()
                    where status = 'PENDING' and payment_id = (select id from payments where order_id = :o)""")
                    .param("o", orderId).update();
            return;
        }
        // Paid online and now cancelled or rejected: the customer's money goes back (same transaction as the status change).
        jdbc.sql("select id from payments where order_id = :o and method = 'ONLINE' and status = 'SUCCESS'").param("o", orderId)
                .query(UUID.class).optional().ifPresent(paymentId -> refunds.queue(paymentId, "ORDER_CLOSED"));
    }

    @Override
    @Transactional
    public Attempt startOnline(UUID orderId, long orderNumber, UUID customerId, int amount, Instant expiresAt) {
        if (!bank.configured()) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "PAYMENTS_NOT_CONFIGURED", "Thanh toán chuyển khoản chưa được cấu hình.");
        }
        UUID paymentId = jdbc.sql("""
                insert into payments (order_id, order_number, customer_id, method, provider, amount) values (:o, :n, :c, 'ONLINE', 'BANK', :a)
                on conflict (order_id) do update set provider = excluded.provider
                returning id""")
                .param("o", orderId).param("n", orderNumber).param("c", customerId).param("a", amount).query(UUID.class).single();
        String status = jdbc.sql("select status from payments where id = :p").param("p", paymentId).query(String.class).single();
        if ("SUCCESS".equals(status)) {
            throw BusinessException.conflict("ALREADY_PAID", "Đơn này đã được thanh toán.");
        }
        boolean open = jdbc.sql("select count(*) from payment_attempts where payment_id = :p and status = 'PENDING' and expires_at > now()")
                .param("p", paymentId).query(Long.class).single() > 0;
        if (!open) {
            int number = jdbc.sql("select coalesce(max(attempt_no), 0) + 1 from payment_attempts where payment_id = :p")
                    .param("p", paymentId).query(Integer.class).single();
            UUID attemptId = UUID.randomUUID();
            jdbc.sql("""
                    insert into payment_attempts (id, payment_id, attempt_no, provider_order_id, request_id, expires_at)
                    values (:id, :p, :n, :po, :rq, :exp)""")
                    .param("id", attemptId).param("p", paymentId).param("n", number).param("po", attemptId.toString())
                    .param("rq", UUID.randomUUID().toString()).param("exp", Timestamp.from(expiresAt)).update();
        }
        return currentAttempt(orderId).orElseThrow();
    }

    @Override
    public Optional<Attempt> currentAttempt(UUID orderId) {
        return jdbc.sql("""
                select a.attempt_no, a.status, a.expires_at, p.order_number, p.amount
                from payment_attempts a join payments p on p.id = a.payment_id
                where p.order_id = :o order by a.attempt_no desc limit 1""")
                .param("o", orderId)
                .query((rs, n) -> {
                    PlatformBankAccount.Details d = bank.details(rs.getLong("order_number"), rs.getInt("amount"));
                    return new Attempt(rs.getInt("attempt_no"), rs.getString("status"), d.bankName(), d.bankBin(), d.accountNumber(),
                            d.accountName(), rs.getInt("amount"), d.message(), d.qrPayload(), rs.getTimestamp("expires_at").toInstant());
                })
                .optional();
    }

    @Override
    public void requestLateRefund(UUID paymentId) {
        if (refunds.queue(paymentId, "LATE_PAYMENT").isPresent()) {
            log.info("Payment {} arrived for an order that cannot use it; refund queued", paymentId);
        }
    }

    @Override
    public Optional<UUID> refundForCase(UUID orderId, UUID caseId, int amount) {
        return refunds.queueForCase(orderId, caseId, amount);
    }

    @Override
    public Optional<RefundSummary> refundOf(UUID orderId) {
        return jdbc.sql("""
                select r.status, r.mode, r.amount, r.failure_reason, r.destination_last4
                from payment_refunds r join payments p on p.id = r.payment_id
                where p.order_id = :o order by r.created_at desc limit 1""").param("o", orderId)
                .query((rs, n) -> new RefundSummary(rs.getString("status"), rs.getString("mode"), rs.getInt("amount"),
                        rs.getString("failure_reason"), rs.getString("destination_last4")))
                .optional();
    }
}
