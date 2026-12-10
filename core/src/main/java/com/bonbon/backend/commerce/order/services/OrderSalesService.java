package com.bonbon.backend.commerce.order.services;


import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Sales figures of one shop, read from its delivered orders. Gross: what customers paid, delivery fee included, with no
 * commission taken off (that is settlement's question). Only {@code DELIVERED} orders count, bucketed by the moment they
 * were delivered, in Vietnam time.
 */
public interface OrderSalesService {

    /** Orders and revenue per day, week (from Monday) or month with at least one delivered order, oldest first. */
    List<Bucket> revenue(UUID vendorId, Instant from, Instant to, String granularity);

    /** Dishes by quantity sold, from the order snapshots (a renamed or removed dish shows the name it had when ordered). */
    List<TopDish> topDishes(UUID vendorId, Instant from, Instant to, int limit);

    /**
     * Portions sold of every dish of the shop that sold in the last {@code weeks} weeks, week by week (oldest first); a week is
     * seven days counted back from {@code now}, by when the order was delivered.
     */
    List<DishWeeks> weeklyDishSales(UUID vendorId, Instant now, int weeks);

    /**
     * Delivered orders that went out in a delivery run next to those that went alone, delivered from `from` up to `to`;
     * for one shop, or every shop when {@code vendorId} is null. Minutes are from leaving the shop to delivered; averages are null
     * when there is nothing to average.
     */
    RunStats deliveryRuns(UUID vendorId, Instant from, Instant to);

    record RunStats(long runs, long batchedOrders, long singleOrders, Double batchedMinutes, Double singleMinutes, Double batchedLateShare,
            Double singleLateShare) {
    }

    record Bucket(LocalDate start, long orders, long revenue) {
    }

    record TopDish(UUID menuItemId, String name, long quantity, long revenue) {
    }

    record DishWeeks(UUID menuItemId, List<Integer> quantities) {
    }
}
