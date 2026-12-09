package com.bonbon.backend.engagement.messaging.realtime;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.bonbon.backend.engagement.messaging.events.MessageSent;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.events.CourierMoved;
import com.bonbon.backend.commerce.order.events.DeliveryIncidentReported;
import com.bonbon.backend.commerce.order.events.DeliveryLate;
import com.bonbon.backend.commerce.order.events.OrderStatusChanged;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;

/**
 * Tells the customer and the shop that an order changed, strictly after the change is committed: a message about a
 * rolled-back change would be a lie, and the client re-fetches anyway.
 */
@Component
class OrderSocketBroadcaster {

    private final OrderSocketRegistry registry;

    OrderSocketBroadcaster(OrderSocketRegistry registry) {
        this.registry = registry;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onChanged(OrderStatusChanged event) {
        push(OrderSocketHandler.customerChannel(event.customerId()), "customer", event);
        // An order nobody has paid for is not the shop's yet (it first hears of it when it becomes PLACED).
        boolean unpaidOnly = event.to() == OrderStatus.PENDING_PAYMENT
                || (event.from() == OrderStatus.PENDING_PAYMENT && event.to() != OrderStatus.PLACED);
        if (!unpaidOnly) {
            push(OrderSocketHandler.vendorChannel(event.vendorId()), "shop", event);
        }
    }

    /** A group cart changed: every listed member re-reads it (the hint carries no data). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onGroupCart(com.bonbon.backend.commerce.grouporder.events.GroupCartChanged event) {
        for (java.util.UUID member : event.recipients()) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("type", "group");
            message.put("cartId", event.cartId());
            message.put("change", event.change());
            deliver(OrderSocketHandler.customerChannel(member), message);
        }
    }

    /** A chat message reaches the other side's open sockets; the sender already has it from the request. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onMessage(MessageSent event) {
        boolean toShop = "CUSTOMER".equals(event.sender());
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "message");
        message.put("channel", toShop ? "shop" : "customer");
        message.put("conversationId", event.conversationId());
        message.put("messageId", event.messageId());
        deliver(toShop ? OrderSocketHandler.vendorChannel(event.vendorId()) : OrderSocketHandler.customerChannel(event.customerId()), message);
    }

    /** A problem on the way changes what the order screens show without a status change: both sides re-read the order. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onDeliveryIncident(DeliveryIncidentReported event) {
        hint(event.orderId(), event.orderNumber(), event.customerId(), event.vendorId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onDeliveryLate(DeliveryLate event) {
        hint(event.orderId(), event.orderNumber(), event.customerId(), event.vendorId());
    }

    private void hint(java.util.UUID orderId, long number, java.util.UUID customerId, java.util.UUID vendorId) {
        for (var side : java.util.List.of(java.util.Map.entry("customer", OrderSocketHandler.customerChannel(customerId)),
                java.util.Map.entry("shop", OrderSocketHandler.vendorChannel(vendorId)))) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("type", "order");
            message.put("channel", side.getKey());
            message.put("orderId", orderId);
            message.put("number", number);
            message.put("from", OrderStatus.OUT_FOR_DELIVERY);
            message.put("to", OrderStatus.OUT_FOR_DELIVERY);
            deliver(side.getValue(), message);
        }
    }

    /** Where the person delivering is: only the order's customer hears it (the shop is the one sending it). */
    @EventListener
    void onCourier(CourierMoved event) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "courier");
        message.put("channel", "customer");
        message.put("orderId", event.orderId());
        message.put("lat", event.lat());
        message.put("lng", event.lng());
        message.put("at", event.at().toString());
        deliver(OrderSocketHandler.customerChannel(event.customerId()), message);
    }

    private void push(String channel, String audience, OrderStatusChanged event) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "order");
        message.put("channel", audience);
        message.put("orderId", event.orderId());
        message.put("number", event.number());
        message.put("from", event.from());
        message.put("to", event.to());
        deliver(channel, message);
    }

    private void deliver(String channel, Map<String, Object> message) {
        Instant now = Instant.now();
        for (OrderSocketRegistry.Subscription s : registry.listeners(channel)) {
            if (now.isAfter(s.validUntil())) {
                OrderSocketHandler.close(s.session(), CloseStatus.POLICY_VIOLATION);
                registry.remove(s.session());
            } else {
                OrderSocketHandler.send(s.session(), message);
            }
        }
    }
}
