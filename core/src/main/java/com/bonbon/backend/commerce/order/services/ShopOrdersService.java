package com.bonbon.backend.commerce.order.services;

import com.bonbon.backend.commerce.order.models.OrderStatus;


import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.shared.persistence.ActorType;

/**
 * A shop working its orders (order-fulfillment). Every call is scoped to one shop: an order of another shop is
 * simply not found. The caller has already proved it acts for {@code vendorId}.
 */
public interface ShopOrdersService {

    /** Newest first, or oldest first when {@code oldestFirst}; {@code statuses} empty means every status except unpaid ones. */
    ShopOrderPage list(UUID vendorId, Collection<OrderStatus> statuses, LocalDate from, LocalDate to, boolean oldestFirst,
            int page, int size);

    ShopOrderDetail get(UUID vendorId, UUID orderId);

    /**
     * The way from the shop to the customer, while the order is confirmed, being prepared or out for delivery: the
     * customer's position is shared only for as long as the shop has to deliver. {@code distanceKm}, {@code durationMinutes}
     * and {@code path} are empty when the road service cannot answer, so the two points still show on the map.
     */
    DeliveryRoute route(UUID vendorId, UUID orderId);

    /**
     * Moves the order one step ({@code to}). The shop may confirm or reject a new order, advance a confirmed one
     * to preparing and out for delivery, mark it delivered, and cancel after confirming. {@code reason} is
     * required for a reject or a cancel.
     */
    ShopOrderDetail transition(UUID vendorId, UUID orderId, OrderStatus to, String reason, ActorType actorType, UUID actorId);

    /**
     * {@code phone} and {@code address} are masked once the order has finished and the report window has passed
     * (view-order-detail.md). {@code responseDeadline} counts down while the order is new; {@code handoverDeadline}
     * from the moment it is confirmed until it leaves the kitchen.
     */
    record ShopOrderDetail(UUID id, long number, OrderStatus status, String paymentMethod, String paymentStatus,
            String customerName, String customerPhone, String deliveryAddress, String note, boolean contactMasked,
            List<Line> items, Totals totals, Instant placedAt, Instant responseDeadline, Instant handoverDeadline,
            List<Step> timeline, DeliveryProblemService.Watch deliveryWatch) {
    }

    /** {@code menuItemId} lets the shop mark the dish sold out from the order; null for a dish since deleted. */
    record Line(String name, int quantity, int unitPrice, int lineTotal, String note, List<LineOption> options, UUID menuItemId, String orderedBy) {
    }

    record LineOption(String group, String name, int priceDelta) {
    }

    record Totals(int itemsTotal, int discount, int deliveryFee, int grandTotal) {
    }

    /** {@code by} is CUSTOMER, SHOP, SYSTEM or ADMIN. */
    record Step(OrderStatus from, OrderStatus to, String by, String reason, Instant at) {
    }

    record RoutePoint(double lat, double lng) {
    }

    record DeliveryRoute(RoutePoint shop, RoutePoint customer, Double distanceKm, Double durationMinutes, List<RoutePoint> path) {
    }

    record ShopOrderSummary(UUID id, long number, OrderStatus status, String customerName, int grandTotal, int itemCount,
            String itemsPreview, Instant placedAt, Instant responseDeadline, Instant handoverDeadline, Integer groupSize) {
    }

    record ShopOrderPage(List<ShopOrderSummary> items, int page, int size, long total) {
    }
}
