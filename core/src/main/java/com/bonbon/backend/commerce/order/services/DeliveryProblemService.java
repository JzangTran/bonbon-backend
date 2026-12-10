package com.bonbon.backend.commerce.order.services;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.events.CourierSignalLost;
import com.bonbon.backend.commerce.order.events.DeliveryIncidentReported;
import com.bonbon.backend.commerce.order.events.DeliveryLate;
import com.bonbon.backend.commerce.order.events.DeliveryStuck;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.persistence.ActorType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Problems on the way (owner 2026-12-09). There is no courier account, so the shop is the one to say an order is held up: why, and
 * how many more minutes it needs. Without a word from the shop the system still notices, every minute, when an order out for
 * delivery is past the time it was expected by ({@link OrderSettings#expectedDelivery()} after it left, or the shop's own estimate)
 * and when the courier's phone stopped sending its position. Both a report and lateness let the customer cancel for free; the money
 * goes back as for any cancelled online order, and the shop carries the failure ({@code DELIVERY_FAILED}).
 */
@Service
public class DeliveryProblemService {

    static final int MAX_REPORTS = 3;
    private static final int BATCH = 200;

    private final JdbcClient jdbc;
    private final OrderRepository orders;
    private final OrderSettings settings;
    private final CourierTrackingService courier;
    private final ApplicationEventPublisher events;
    private final OrderTransitions transitions;

    DeliveryProblemService(JdbcClient jdbc, OrderRepository orders, OrderSettings settings, CourierTrackingService courier,
            ApplicationEventPublisher events, OrderTransitions transitions) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.settings = settings;
        this.courier = courier;
        this.events = events;
        this.transitions = transitions;
    }

    /** The newest problem the shop reported for an order. */
    @io.swagger.v3.oas.annotations.media.Schema(name = "DeliveryProblemIncident")
    public record Incident(String reason, String note, int delayMinutes, Instant reportedAt) {
    }

    /**
     * Where an order out for delivery stands: the newest report, when it is now expected, whether that time has passed, and whether
     * the customer may cancel it (only while it is on its way and something went wrong). Null for orders not out for delivery.
     */
    @io.swagger.v3.oas.annotations.media.Schema(name = "DeliveryProblemWatch")
    public record Watch(Incident incident, Instant expectedBy, boolean late, boolean customerMayCancel, Integer runStop, Integer runSize) {
    }

    @Transactional
    public Watch report(UUID vendorId, UUID orderId, String reason, String note, int delayMinutes, UUID by, Instant now) {
        Order order = orders.findByIdAndVendorId(orderId, vendorId).filter(o -> o.getStatus() != OrderStatus.PENDING_PAYMENT)
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
        if (order.getStatus() != OrderStatus.OUT_FOR_DELIVERY) {
            throw BusinessException.conflict("NOT_OUT_FOR_DELIVERY", "Chỉ báo sự cố được khi đơn đang giao.")
                    .withProperty("status", order.getStatus().name());
        }
        int earlier = jdbc.sql("select count(*) from ordering.order_delivery_incidents where order_id = :o").param("o", order.getId()).query(Integer.class).single();
        if (earlier >= MAX_REPORTS) {
            throw BusinessException.conflict("TOO_MANY_INCIDENT_REPORTS", "Đơn này đã báo sự cố " + MAX_REPORTS + " lần. Hãy giao xong hoặc huỷ đơn.");
        }
        jdbc.sql("""
                insert into ordering.order_delivery_incidents (id, order_id, reason, note, delay_minutes, reported_by, reported_at)
                values (:id, :o, :r, :n, :d, :b, :at)""")
                .param("id", UUID.randomUUID()).param("o", order.getId()).param("r", reason).param("n", note == null || note.isBlank() ? null : note.strip())
                .param("d", delayMinutes).param("b", by).param("at", java.sql.Timestamp.from(now)).update();
        Instant expectedBy = now.plus(Duration.ofMinutes(delayMinutes));
        // a new estimate starts the clock again: lateness is judged against it, and a stuck order leaves the administrators' queue
        jdbc.sql("update ordering.orders set delivery_late_at = null, delivery_stuck_at = null where id = :o").param("o", order.getId()).update();
        events.publishEvent(new DeliveryIncidentReported(order.getId(), order.getNumber(), order.getCustomerId(), order.getVendorId(), reason,
                note, delayMinutes, expectedBy));
        return watchOf(order, now);
    }

    /** For an order screen. */
    @Transactional(readOnly = true)
    public Watch watchOf(Order order, Instant now) {
        if (order.getStatus() != OrderStatus.OUT_FOR_DELIVERY || order.getOutForDeliveryAt() == null) {
            return null;
        }
        Optional<Incident> incident = latest(order.getId());
        var run = jdbc.sql("select run_stop, run_expected_minutes, (select count(*) from ordering.orders x where x.delivery_run_id = o.delivery_run_id) from ordering.orders o where o.id = :o")
                .param("o", order.getId()).query((rs, n) -> new Object[] {rs.getObject(1), rs.getObject(2), rs.getInt(3)}).single();
        Integer runMinutes = run[1] == null ? null : ((Number) run[1]).intValue();
        Instant expectedBy = incident.map(i -> i.reportedAt().plus(Duration.ofMinutes(i.delayMinutes())))
                .orElse(order.getOutForDeliveryAt().plus(baseExpected(runMinutes)));
        boolean late = now.isAfter(expectedBy);
        boolean inRun = run[0] != null;
        return new Watch(incident.orElse(null), expectedBy, late, late || incident.isPresent(), inRun ? ((Number) run[0]).intValue() : null,
                inRun ? (Integer) run[2] : null);
    }

    public boolean customerMayCancel(Order order, Instant now) {
        Watch watch = watchOf(order, now);
        return watch != null && watch.customerMayCancel();
    }

    /**
     * Every minute: tells the customer and the shop once when an order turns late, the shop once when the courier's phone went quiet,
     * and puts an order in the administrators' queue once it is {@link OrderSettings#stuckAfter()} past its expected time.
     */
    @Transactional
    public void watch(Instant now) {
        record Row(UUID id, long number, UUID customerId, UUID vendorId, java.sql.Timestamp outForDeliveryAt, java.sql.Timestamp deliveryLateAt,
                java.sql.Timestamp courierLostAlertedAt, java.sql.Timestamp deliveryStuckAt, java.sql.Timestamp reportedAt, Integer delayMinutes, Integer runMinutes) {
        }
        List<Row> rows = jdbc.sql("""
                select o.id, o.number, o.customer_id, o.vendor_id, o.out_for_delivery_at, o.delivery_late_at, o.courier_lost_alerted_at, o.delivery_stuck_at,
                       i.reported_at, i.delay_minutes, o.run_expected_minutes as run_minutes
                from ordering.orders o
                left join lateral (select reported_at, delay_minutes from ordering.order_delivery_incidents d
                                   where d.order_id = o.id order by reported_at desc limit 1) i on true
                where o.status = 'OUT_FOR_DELIVERY' and o.out_for_delivery_at is not null
                order by o.out_for_delivery_at limit :n""").param("n", BATCH).query(Row.class).list();
        for (Row r : rows) {
            Instant expectedBy = r.reportedAt() != null ? r.reportedAt().toInstant().plus(Duration.ofMinutes(r.delayMinutes()))
                    : r.outForDeliveryAt().toInstant().plus(baseExpected(r.runMinutes()));
            if (r.deliveryLateAt() == null && now.isAfter(expectedBy)
                    && jdbc.sql("update ordering.orders set delivery_late_at = :t where id = :o and delivery_late_at is null")
                            .param("t", java.sql.Timestamp.from(now)).param("o", r.id()).update() == 1) {
                events.publishEvent(new DeliveryLate(r.id(), r.number(), r.customerId(), r.vendorId(), expectedBy));
            }
            if (r.deliveryStuckAt() == null && now.isAfter(expectedBy.plus(settings.stuckAfter()))
                    && jdbc.sql("update ordering.orders set delivery_stuck_at = :t where id = :o and delivery_stuck_at is null")
                            .param("t", java.sql.Timestamp.from(now)).param("o", r.id()).update() == 1) {
                events.publishEvent(new DeliveryStuck(r.id(), r.number(), r.customerId(), r.vendorId(), expectedBy));
            }
            if (r.courierLostAlertedAt() == null) {
                Optional<Instant> seen = courier.lastSeen(r.id());
                if (seen.isPresent() && now.isAfter(seen.get().plus(settings.courierLost()))
                        && jdbc.sql("update ordering.orders set courier_lost_alerted_at = :t where id = :o and courier_lost_alerted_at is null")
                                .param("t", java.sql.Timestamp.from(now)).param("o", r.id()).update() == 1) {
                    events.publishEvent(new CourierSignalLost(r.id(), r.number(), r.vendorId(), seen.get()));
                }
            }
        }
    }

    /** One order in the administrators' queue: who, since when, what the shop said, and when the courier's phone was last heard from. */
    @io.swagger.v3.oas.annotations.media.Schema(name = "StuckDelivery")
    public record Stuck(UUID orderId, long orderNumber, UUID vendorId, String vendorName, Instant outForDeliveryAt, Instant expectedBy,
            Instant stuckAt, int minutesLate, Incident incident, Instant courierLastSeen) {
    }

    /** The administrators' queue, longest-waiting first. */
    @Transactional(readOnly = true)
    public List<Stuck> stuck(Instant now) {
        record Row(UUID id, long number, UUID vendorId, String vendorName, java.sql.Timestamp outForDeliveryAt, java.sql.Timestamp deliveryStuckAt, Integer runMinutes) {
        }
        List<Row> rows = jdbc.sql("""
                select id, number, vendor_id, vendor_name, out_for_delivery_at, delivery_stuck_at, run_expected_minutes as run_minutes from ordering.orders
                where status = 'OUT_FOR_DELIVERY' and delivery_stuck_at is not null order by delivery_stuck_at limit :n""")
                .param("n", BATCH).query(Row.class).list();
        return rows.stream().map(r -> {
            Optional<Incident> incident = latest(r.id());
            Instant expectedBy = incident.map(i -> i.reportedAt().plus(Duration.ofMinutes(i.delayMinutes())))
                    .orElse(r.outForDeliveryAt().toInstant().plus(baseExpected(r.runMinutes())));
            int late = (int) Math.max(0, Duration.between(expectedBy, now).toMinutes());
            return new Stuck(r.id(), r.number(), r.vendorId(), r.vendorName(), r.outForDeliveryAt().toInstant(), expectedBy,
                    r.deliveryStuckAt().toInstant(), late, incident.orElse(null), courier.lastSeen(r.id()).orElse(null));
        }).toList();
    }

    /**
     * An administrator cancels a stuck order for the customer: online money goes back in full, the shop carries the failure
     * ({@code DELIVERY_FAILED}), and the reason shows in the order's history next to who did it.
     */
    @Transactional
    public void cancelStuck(UUID adminId, UUID orderId, String reason) {
        Order order = orders.findById(orderId).orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
        if (order.getStatus() != OrderStatus.OUT_FOR_DELIVERY) {
            throw BusinessException.conflict("NOT_OUT_FOR_DELIVERY", "Đơn không còn đang giao.").withProperty("status", order.getStatus().name());
        }
        transitions.move(order, OrderStatus.CANCELLED, ActorType.ADMIN, adminId, reason.strip());
    }

    /** How long after leaving the shop an order is expected: the usual time, or for a stop of a run the time worked out for that stop. */
    private Duration baseExpected(Integer runMinutes) {
        return runMinutes == null ? settings.expectedDelivery() : Duration.ofMinutes(runMinutes);
    }

    private Optional<Incident> latest(UUID orderId) {
        return jdbc.sql("""
                select reason, note, delay_minutes, reported_at from ordering.order_delivery_incidents
                where order_id = :o order by reported_at desc limit 1""").param("o", orderId)
                .query((rs, n) -> new Incident(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getTimestamp(4).toInstant())).optional();
    }
}
