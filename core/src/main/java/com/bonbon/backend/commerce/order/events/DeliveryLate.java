package com.bonbon.backend.commerce.order.events;

import java.time.Instant;
import java.util.UUID;

/**
 * An order out for delivery passed the time it was expected by (the usual time for the area, or the delay the shop reported) and is
 * still not delivered. Sent once per order; the customer may now cancel for free. Published in the transaction that marked it.
 */
public record DeliveryLate(UUID orderId, long orderNumber, UUID customerId, UUID vendorId, Instant expectedBy) {
}
