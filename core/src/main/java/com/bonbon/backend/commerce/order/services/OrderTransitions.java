package com.bonbon.backend.commerce.order.services;

import static com.bonbon.backend.commerce.order.models.OrderStatus.CANCELLED;
import static com.bonbon.backend.commerce.order.models.OrderStatus.CONFIRMED;
import static com.bonbon.backend.commerce.order.models.OrderStatus.DELIVERED;
import static com.bonbon.backend.commerce.order.models.OrderStatus.NOT_DELIVERED;
import static com.bonbon.backend.commerce.order.models.OrderStatus.OUT_FOR_DELIVERY;
import static com.bonbon.backend.commerce.order.models.OrderStatus.PENDING_PAYMENT;
import static com.bonbon.backend.commerce.order.models.OrderStatus.PLACED;
import static com.bonbon.backend.commerce.order.models.OrderStatus.PREPARING;
import static com.bonbon.backend.commerce.order.models.OrderStatus.REJECTED;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.persistence.ActorType;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.marketplace.merchant.services.VoucherService;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.events.OrderStatusChanged;
import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.entity.OrderItem;
import com.bonbon.backend.commerce.order.entity.OrderStatusHistory;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.commerce.order.repository.OrderStatusHistoryRepository;
import com.bonbon.backend.commerce.order.services.OnlinePayments;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The one place an order changes status (flows/order/README.md). Every change is a conditional update ("only if it
 * is still in the status I read"), a history row and an {@link OrderStatusChanged} event, all in the caller's
 * transaction. The side effects of a terminal status (stock back, COD paid) happen here too.
 */
@Component
public class OrderTransitions {

    /** Who may do what, one step at a time; any other move is rejected. */
    enum Actor {
        CUSTOMER, SHOP, SYSTEM;

        static Actor of(ActorType type) {
            return switch (type) {
                case CUSTOMER -> CUSTOMER;
                case SHOP_ACCOUNT -> SHOP;
                case SYSTEM, ADMIN -> SYSTEM;
                // a developer only reads the API reference and holds no order permission
                case DEVELOPER -> throw new IllegalStateException("A developer session cannot move an order.");
            };
        }
    }

    private static final Map<Actor, Map<OrderStatus, Set<OrderStatus>>> ALLOWED = new EnumMap<>(Actor.class);

    static {
        ALLOWED.put(Actor.CUSTOMER, Map.of(
                PENDING_PAYMENT, Set.of(CANCELLED),
                PLACED, Set.of(CANCELLED),
                CONFIRMED, Set.of(CANCELLED),
                // cancelling on the way only when it is late or the shop reported a problem (DeliveryProblemService)
                OUT_FOR_DELIVERY, Set.of(DELIVERED, NOT_DELIVERED, CANCELLED)));
        ALLOWED.put(Actor.SHOP, Map.of(
                PLACED, Set.of(CONFIRMED, REJECTED),
                CONFIRMED, Set.of(PREPARING, CANCELLED),
                PREPARING, Set.of(OUT_FOR_DELIVERY, CANCELLED),
                // giving up on the way (accident, lost the food), with a reason; counts against the shop
                OUT_FOR_DELIVERY, Set.of(DELIVERED, CANCELLED)));
        ALLOWED.put(Actor.SYSTEM, Map.of(
                // Payment arrived (PLACED) or the payment window ran out (CANCELLED).
                PENDING_PAYMENT, Set.of(PLACED, CANCELLED),
                PLACED, Set.of(REJECTED),
                CONFIRMED, Set.of(CANCELLED),
                PREPARING, Set.of(CANCELLED),
                // A no-show case ends it: the customer did not take it, did take it, or the shop never came.
                OUT_FOR_DELIVERY, Set.of(DELIVERED, NOT_DELIVERED, CANCELLED)));
    }

    private final OrderRepository orders;
    private final OrderStatusHistoryRepository history;
    private final ShopOrderingService shops;
    private final VoucherService vouchers;
    private final ApplicationEventPublisher events;
    private final OnlinePayments payments;

    public OrderTransitions(OrderRepository orders, OrderStatusHistoryRepository history, ShopOrderingService shops, VoucherService vouchers, ApplicationEventPublisher events,
            OnlinePayments payments) {
        this.orders = orders;
        this.history = history;
        this.shops = shops;
        this.vouchers = vouchers;
        this.events = events;
        this.payments = payments;
    }

    /** Publishes the "placed" event for a brand-new order. */
    public void placed(Order order) {
        events.publishEvent(new OrderStatusChanged(order.getId(), order.getNumber(), order.getCustomerId(), order.getVendorId(), null,
                order.getStatus(), ActorType.CUSTOMER));
    }

    /**
     * Moves {@code order} (just read by the caller, inside the caller's transaction) to {@code to}. Fails with
     * {@code ORDER_ALREADY_CHANGED} when somebody else got there first, {@code INVALID_TRANSITION} when the move is
     * not allowed from the current status, and {@code REASON_REQUIRED} when a reject or cancel by the shop has none.
     */
    public void move(Order order, OrderStatus to, ActorType actorType, UUID actorId, String reason) {
        Actor actor = Actor.of(actorType);
        OrderStatus from = order.getStatus();
        if (from == to) {
            throw alreadyChanged();
        }
        if (!ALLOWED.get(actor).getOrDefault(from, Set.of()).contains(to)) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_TRANSITION", "Đơn đang ở trạng thái không thể chuyển sang bước này.")
                    .withProperty("status", from.name());
        }
        String cleanReason = reason == null || reason.isBlank() ? null : reason.strip();
        if (actor == Actor.SHOP && (to == REJECTED || to == CANCELLED) && cleanReason == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REASON_REQUIRED", "Vui lòng nhập lý do.");
        }
        // Read what the side effects need now: the update below clears the persistence context.
        Map<UUID, Integer> toReturn = new java.util.LinkedHashMap<>();
        UUID voucherToRelease = to == REJECTED || to == CANCELLED ? order.getVoucherId() : null;
        if (to == REJECTED || to == CANCELLED) {
            for (OrderItem item : order.getItems()) {
                toReturn.merge(item.getMenuItemId(), item.getQuantity(), Integer::sum);
            }
        }
        Instant now = Instant.now();
        String paymentStatus = null;
        boolean cashCollected = to == DELIVERED && "COD".equals(order.getPaymentMethod());
        if (cashCollected) {
            paymentStatus = "PAID";
        }
        // Paid online: the shop's response clock starts now, not when the unpaid order was created.
        boolean paidOnline = from == PENDING_PAYMENT && to == PLACED;
        if (paidOnline) {
            paymentStatus = "PAID";
        }
        int changed = orders.transition(order.getId(), from, to, now, to == CONFIRMED ? now : null,
                to == OUT_FOR_DELIVERY ? now : null, to.isTerminal() ? now : null, paidOnline ? now : null, paymentStatus);
        if (changed == 0) {
            throw alreadyChanged();
        }
        history.save(new OrderStatusHistory(order.getId(), from, to, actorType, actorId, cleanReason));
        toReturn.forEach(shops::returnStock);
        if (voucherToRelease != null) {
            vouchers.release(voucherToRelease);
        }
        if (cashCollected) {
            payments.cashCollected(order.getId());
        }
        if (to == REJECTED || to == CANCELLED) {
            payments.orderClosed(order.getId());
        }
        events.publishEvent(new OrderStatusChanged(order.getId(), order.getNumber(), order.getCustomerId(), order.getVendorId(), from, to, actorType));
    }

    private static BusinessException alreadyChanged() {
        return new BusinessException(HttpStatus.CONFLICT, "ORDER_ALREADY_CHANGED", "Đơn hàng vừa được cập nhật. Hãy tải lại để xem trạng thái mới.");
    }
}
