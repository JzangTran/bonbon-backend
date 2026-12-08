package com.bonbon.backend.commerce.order.events;

import java.time.Instant;
import java.util.UUID;

/**
 * The person delivering an order reported where they are. Published outside any transaction (nothing is stored in the database),
 * so listeners use a plain {@code @EventListener}; only the order's customer may be told.
 */
public record CourierMoved(UUID orderId, UUID customerId, double lat, double lng, Instant at) {
}
