package com.bonbon.backend.commerce.payment.services;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.commerce.payment.events.RefundCompleted;
import com.bonbon.backend.commerce.payment.events.RefundNeedsDestination;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Queues the refunds owed to customers (pay-online.md "Refunds"). The customer paid by bank transfer into Bonbon's own
 * account, so every refund is a manual bank transfer: a request waits for the customer's account and then for an admin
 * ({@link RefundDesk}). A request is a row written in the same transaction as the event that causes it.
 */
@Component
public class PaymentRefunds {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    PaymentRefunds(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    /**
     * Asks for everything still owed on a paid payment. Idempotent per payment and reason: a retry of the same event
     * queues nothing twice. Runs in the caller's transaction.
     */
    public Optional<UUID> queue(UUID paymentId, String reason) {
        UUID id = UUID.randomUUID();
        int queued = jdbc.sql("""
                insert into payment_refunds (id, payment_id, reason, amount, mode, status, provider_order_id)
                select :id, p.id, :reason, p.amount - p.refunded_amount, 'MANUAL', 'NEEDS_DESTINATION', :idText
                from payments p where p.id = :p and p.status = 'SUCCESS' and p.amount - p.refunded_amount > 0
                on conflict (payment_id, reason) where case_id is null do nothing""")
                .param("id", id).param("reason", reason).param("idText", id.toString()).param("p", paymentId).update();
        if (queued == 0) {
            return Optional.empty();
        }
        log(id, "QUEUED", "SYSTEM", null, reason);
        askForDestination(id);
        return Optional.of(id);
    }

    /** Gives the customer back {@code amount} of what they paid for an upheld order case, once per case. Runs in the caller's transaction. */
    public Optional<UUID> queueForCase(UUID orderId, UUID caseId, int amount) {
        UUID id = UUID.randomUUID();
        int queued = jdbc.sql("""
                insert into payment_refunds (id, payment_id, case_id, reason, amount, mode, status, provider_order_id)
                select :id, p.id, :case, 'CASE_UPHELD', :amount, 'MANUAL', 'NEEDS_DESTINATION', :idText
                from payments p where p.order_id = :order and p.status in ('SUCCESS', 'REFUNDED') and p.amount - p.refunded_amount >= :amount
                on conflict (payment_id, case_id) where case_id is not null do nothing""")
                .param("id", id).param("case", caseId).param("amount", amount).param("idText", id.toString()).param("order", orderId).update();
        if (queued == 0) {
            return Optional.empty();
        }
        log(id, "QUEUED", "SYSTEM", null, "CASE_UPHELD");
        askForDestination(id);
        return Optional.of(id);
    }

    void log(UUID refundId, String action, String actorType, UUID actorId, String detail) {
        jdbc.sql("insert into payment_refund_log (refund_id, action, actor_type, actor_id, detail) values (:r, :a, :t, :i, :d)")
                .param("r", refundId).param("a", action).param("t", actorType).param("i", actorId).param("d", detail).update();
    }

    /** Marks the payment refunded by {@code amount} (fully refunded once the sum reaches what was paid). */
    void applyToPayment(UUID paymentId, int amount) {
        jdbc.sql("""
                update payments set refunded_amount = refunded_amount + :a,
                       status = case when refunded_amount + :a >= amount then 'REFUNDED' else status end, updated_at = now()
                where id = :p""").param("a", amount).param("p", paymentId).update();
    }

    void publishCompleted(UUID refundId) {
        jdbc.sql("""
                select p.order_id, p.order_number, p.customer_id, r.amount, r.mode
                from payment_refunds r join payments p on p.id = r.payment_id where r.id = :id""")
                .param("id", refundId)
                .query((rs, n) -> new RefundCompleted(rs.getObject("order_id", UUID.class), rs.getLong("order_number"),
                        rs.getObject("customer_id", UUID.class), rs.getInt("amount"), rs.getString("mode")))
                .optional().ifPresent(events::publishEvent);
    }

    void askForDestination(UUID refundId) {
        jdbc.sql("""
                select p.order_id, p.order_number, p.customer_id, r.amount
                from payment_refunds r join payments p on p.id = r.payment_id where r.id = :id""")
                .param("id", refundId)
                .query((rs, n) -> new RefundNeedsDestination(rs.getObject("order_id", UUID.class), rs.getLong("order_number"),
                        rs.getObject("customer_id", UUID.class), rs.getInt("amount")))
                .optional().ifPresent(events::publishEvent);
    }

    static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
