package com.bonbon.backend.commerce.payment.events;

import java.util.UUID;

/** The customer has their money back; {@code mode} says how (GATEWAY through MoMo, MANUAL by a bank transfer). */
public record RefundCompleted(UUID orderId, long orderNumber, UUID customerId, int amount, String mode) {
}
