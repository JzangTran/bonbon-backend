package com.bonbon.backend.commerce.order.events;

import java.time.Instant;
import java.util.UUID;

/** The courier's phone sent positions for an order out for delivery, then went silent; only the shop is told, once per order. */
public record CourierSignalLost(UUID orderId, long orderNumber, UUID vendorId, Instant lastSeen) {
}
