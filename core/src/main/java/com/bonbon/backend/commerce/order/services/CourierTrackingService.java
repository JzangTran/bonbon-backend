package com.bonbon.backend.commerce.order.services;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Where the person delivering an order is (owner 2026-12-09). There is no courier actor: whoever delivers uses the shop's account,
 * and their phone sends its position while the order is {@code OUT_FOR_DELIVERY}. Only the latest position is kept, in Redis for a
 * couple of minutes; it is never written to the database and is dropped as soon as the order ends. Only the order's own customer
 * may read it, together with the way left and a time estimate.
 */
public interface CourierTrackingService {

    /** The shop's phone reports where it is; the customer's open sockets hear of it at once. */
    void report(UUID vendorId, UUID orderId, double lat, double lng, Instant now);

    /** What the customer's map shows: where the courier is (null before the first report), the shop, the drop-off and the way left. */
    Track track(UUID customerId, UUID orderId, Instant now);

    /** When the courier's phone last sent a position for the order (kept 3 hours), empty if it never did. */
    java.util.Optional<Instant> lastSeen(UUID orderId);

    @io.swagger.v3.oas.annotations.media.Schema(name = "CourierTrackPoint")
    record Point(double lat, double lng) {
    }

    /** {@code at}: when the phone sent it. */
    @io.swagger.v3.oas.annotations.media.Schema(name = "CourierLastPosition")
    record Courier(double lat, double lng, Instant at) {
    }

    /**
     * {@code distanceKm} and {@code durationMinutes} are what is left of the way (from the courier, or from the shop before the
     * first report); null when no road route could be had. {@code path} runs from the courier (or the shop) to the customer.
     */
    @io.swagger.v3.oas.annotations.media.Schema(name = "CourierTrackModel")
    record Track(Courier courier, Point shop, Point destination, Double distanceKm, Double durationMinutes, List<Point> path) {
    }
}
