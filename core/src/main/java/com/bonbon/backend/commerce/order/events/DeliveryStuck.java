package com.bonbon.backend.commerce.order.events;

import java.time.Instant;
import java.util.UUID;

/**
 * An order out for delivery is still not delivered {@code order.delivery_stuck_minutes} after it was expected, and the shop has not
 * reported a new estimate: it is now in the administrators' queue. Sent once per order (again only after the shop reports a new
 * estimate and misses that too). Published in the transaction that marked it.
 */
public record DeliveryStuck(UUID orderId, long orderNumber, UUID customerId, UUID vendorId, Instant expectedBy) {
}
