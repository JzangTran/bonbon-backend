package com.bonbon.backend.commerce.order.services;

import java.time.Duration;

import com.bonbon.backend.shared.settings.SystemSettingsService;
import org.springframework.stereotype.Component;

/** The order timers (flows/order/README.md "Scheduled jobs"); values are system settings, not constants. */
@Component
public class OrderSettings {

    static final String SELLER_RESPONSE_MINUTES = "order.seller_response_minutes";
    static final String HANDOVER_MINUTES = "order.handover_minutes";
    static final String AUTO_DELIVERED_HOURS = "order.auto_delivered_hours";
    static final String PAYMENT_MINUTES = "order.payment_minutes";
    static final String DELIVERY_EXPECTED_MINUTES = "order.delivery_expected_minutes";
    static final String COURIER_LOST_MINUTES = "order.courier_lost_minutes";
    static final String DELIVERY_STUCK_MINUTES = "order.delivery_stuck_minutes";
    static final String RUN_STOP_MINUTES = "order.run_stop_minutes";
    static final String RUN_MAX_MINUTES = "order.run_max_minutes";
    static final String RUN_TIGHT_MINUTES = "order.run_tight_minutes";

    private final SystemSettingsService settings;

    public OrderSettings(SystemSettingsService settings) {
        this.settings = settings;
    }

    /** How long a new order may wait for the shop before the system rejects it. */
    public Duration sellerResponse() {
        return Duration.ofMinutes(settings.getLong(SELLER_RESPONSE_MINUTES, 10));
    }

    /** How long after confirmation the shop has to hand the food over before the system cancels. */
    public Duration handover() {
        return Duration.ofMinutes(settings.getLong(HANDOVER_MINUTES, 90));
    }

    /** How long after leaving the shop an order counts as delivered when nobody says so. */
    public Duration autoDelivered() {
        return Duration.ofHours(settings.getLong(AUTO_DELIVERED_HOURS, 3));
    }

    /** How long an online order may wait for its payment before the system cancels it. */
    public Duration paymentWindow() {
        return Duration.ofMinutes(settings.getLong(PAYMENT_MINUTES, 15));
    }

    /** How long the way from the shop should take inside one area; later than that (plus any delay the shop reported) is late. */
    public Duration expectedDelivery() {
        return Duration.ofMinutes(settings.getLong(DELIVERY_EXPECTED_MINUTES, 30));
    }

    /** How long the courier's phone may stay silent, after it has sent a position, before the shop is told. */
    public Duration courierLost() {
        return Duration.ofMinutes(settings.getLong(COURIER_LOST_MINUTES, 5));
    }

    /** Time spent handing the food over at each stop of a delivery run. */
    public int runStopMinutes() {
        return settings.getInt(RUN_STOP_MINUTES, 3);
    }

    /** The latest a stop of a run is ever expected: later than this is late, however many orders share the run. */
    public int runMaxMinutes() {
        return settings.getInt(RUN_MAX_MINUTES, 30);
    }

    /** Up to this many minutes from leaving the shop a stop is comfortable; between this and {@link #runMaxMinutes()} it is tight. */
    public int runTightMinutes() {
        return settings.getInt(RUN_TIGHT_MINUTES, 20);
    }

    /** How long past its expected time an order on its way may go, with nothing done about it, before an administrator steps in. */
    public Duration stuckAfter() {
        return Duration.ofMinutes(settings.getLong(DELIVERY_STUCK_MINUTES, 30));
    }
}
