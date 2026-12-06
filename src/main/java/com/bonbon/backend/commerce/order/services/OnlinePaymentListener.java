package com.bonbon.backend.commerce.order.services;

import com.bonbon.backend.shared.persistence.ActorType;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.commerce.order.services.OnlinePayments;
import com.bonbon.backend.commerce.order.events.PaymentConfirmed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Reacts to a confirmed bank transfer inside the webhook transaction (a plain event listener, on purpose): an unpaid order
 * becomes a placed one at once, and money that arrives for an order that is already closed is queued for a refund.
 */
@Component
class OnlinePaymentListener {

    private static final Logger log = LoggerFactory.getLogger(OnlinePaymentListener.class);

    private final OrderRepository orders;
    private final OrderTransitions transitions;
    private final OnlinePayments payments;

    OnlinePaymentListener(OrderRepository orders, OrderTransitions transitions, OnlinePayments payments) {
        this.orders = orders;
        this.transitions = transitions;
        this.payments = payments;
    }

    @EventListener
    void onPaid(PaymentConfirmed event) {
        Order order = orders.findById(event.orderId()).orElse(null);
        if (order == null) {
            log.error("Payment {} confirmed for an unknown order {}", event.paymentId(), event.orderId());
            payments.requestLateRefund(event.paymentId());
            return;
        }
        if (order.getStatus() == OrderStatus.PENDING_PAYMENT) {
            transitions.move(order, OrderStatus.PLACED, ActorType.SYSTEM, null, null);
        } else {
            // Cancelled by the payment timeout (or by the customer) a moment before the money came in: never revived.
            log.info("Payment {} arrived for order {} which is {}", event.paymentId(), order.getId(), order.getStatus());
            payments.requestLateRefund(event.paymentId());
        }
    }
}
