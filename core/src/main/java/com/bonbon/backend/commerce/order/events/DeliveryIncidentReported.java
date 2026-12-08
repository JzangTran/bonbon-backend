package com.bonbon.backend.commerce.order.events;

import java.time.Instant;
import java.util.UUID;

/**
 * The shop reported a problem on the way for an order out for delivery: why ({@code reason}: VEHICLE, ACCIDENT, TRAFFIC, WEATHER,
 * LOST, OTHER), an optional note, and by when it now expects to arrive. The customer may now cancel for free. Published in the
 * transaction that stored it.
 */
public record DeliveryIncidentReported(UUID orderId, long orderNumber, UUID customerId, UUID vendorId, String reason, String note,
        int delayMinutes, Instant expectedBy) {
}
