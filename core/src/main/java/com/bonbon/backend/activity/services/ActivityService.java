package com.bonbon.backend.activity.services;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.activity.dto.ActivityRequests;
import com.bonbon.backend.activity.dto.ActivityViews;
import com.bonbon.backend.activity.models.EventType;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores what the app reports. An event missing a field its type needs is dropped rather than failing the batch, so one bad event
 * never makes the app resend the rest; the receipt says how many were dropped.
 */
@Service
public class ActivityService {

    static final Duration MAX_AGE = Duration.ofDays(3);
    static final int BATCHES_PER_MINUTE = 30;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final NamedParameterJdbcTemplate named;
    private final JdbcClient jdbc;
    private final RateLimiter limiter;
    private final Clock clock;

    ActivityService(NamedParameterJdbcTemplate named, JdbcClient jdbc, RateLimiter limiter, Clock clock) {
        this.named = named;
        this.jdbc = jdbc;
        this.limiter = limiter;
        this.clock = clock;
    }

    /** Who sent the batch: the signed-in customer (null for a guest) and the app's platform and version headers. */
    public record Sender(UUID customerId, String platform, String appVersion) {
    }

    @Transactional
    public ActivityViews.Receipt record(Sender sender, ActivityRequests.Batch batch) {
        if (!limiter.tryAcquire("activity:" + batch.deviceId(), BATCHES_PER_MINUTE, Duration.ofMinutes(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS", "Gửi quá nhiều lô sự kiện trong một phút.");
        }
        Instant now = clock.instant();
        List<MapSqlParameterSource> rows = new ArrayList<>();
        for (ActivityRequests.Event e : batch.events()) {
            if (!complete(e) || e.at().isBefore(now.minus(MAX_AGE))) {
                continue;
            }
            rows.add(row(sender, batch, e, e.at().isAfter(now) ? now : e.at(), now));
        }
        if (!rows.isEmpty()) {
            named.batchUpdate("""
                    insert into activity.events (occurred_at, received_at, customer_id, device_id, session_id, platform, app_version, type, surface,
                                                 shop_id, dish_id, category_id, query, result_count, quantity, position, items, lat, lng)
                    values (:occurredAt, :receivedAt, :customerId, :deviceId, :sessionId, :platform, :appVersion, :type, :surface,
                            :shopId, :dishId, :categoryId, :query, :resultCount, :quantity, :position, cast(:items as jsonb), :lat, :lng)""",
                    rows.toArray(MapSqlParameterSource[]::new));
        }
        return new ActivityViews.Receipt(rows.size(), batch.events().size() - rows.size());
    }

    /** Deletes everything recorded while the customer was signed in. */
    @Transactional
    public ActivityViews.Cleared clear(UUID customerId) {
        return new ActivityViews.Cleared(jdbc.sql("delete from activity.events where customer_id = :c").param("c", customerId).update());
    }

    static boolean complete(ActivityRequests.Event e) {
        return switch (e.type()) {
            case APP_OPEN -> true;
            case SEARCH -> e.query() != null && !e.query().isBlank();
            case CATEGORY_OPEN -> e.categoryId() != null;
            case IMPRESSION -> e.surface() != null && e.items() != null && !e.items().isEmpty();
            case SHOP_VIEW, CHECKOUT_START -> e.shopId() != null;
            case DISH_VIEW -> e.dishId() != null && e.shopId() != null;
            case CART_ADD, CART_REMOVE -> e.dishId() != null && e.shopId() != null && e.quantity() != null;
        };
    }

    private static MapSqlParameterSource row(Sender sender, ActivityRequests.Batch batch, ActivityRequests.Event e, Instant at, Instant now) {
        EventType t = e.type();
        boolean dish = t == EventType.DISH_VIEW || t == EventType.CART_ADD || t == EventType.CART_REMOVE;
        boolean shop = dish || t == EventType.SHOP_VIEW || t == EventType.CHECKOUT_START;
        boolean located = e.lat() != null && e.lng() != null;
        return new MapSqlParameterSource()
                .addValue("occurredAt", java.sql.Timestamp.from(at))
                .addValue("receivedAt", java.sql.Timestamp.from(now))
                .addValue("customerId", sender.customerId())
                .addValue("deviceId", batch.deviceId())
                .addValue("sessionId", batch.sessionId())
                .addValue("platform", sender.platform())
                .addValue("appVersion", sender.appVersion())
                .addValue("type", t.name())
                .addValue("surface", e.surface() == null ? null : e.surface().name())
                .addValue("shopId", shop ? e.shopId() : null)
                .addValue("dishId", dish ? e.dishId() : null)
                .addValue("categoryId", t == EventType.CATEGORY_OPEN ? e.categoryId() : null)
                .addValue("query", t == EventType.SEARCH ? e.query().strip().replaceAll("\\s+", " ") : null)
                .addValue("resultCount", t == EventType.SEARCH ? e.resultCount() : null)
                .addValue("quantity", t == EventType.CART_ADD || t == EventType.CART_REMOVE ? e.quantity() : null)
                .addValue("position", t == EventType.SHOP_VIEW || t == EventType.DISH_VIEW ? e.position() : null)
                .addValue("items", t == EventType.IMPRESSION ? items(e.items()) : null)
                .addValue("lat", located ? round(e.lat()) : null)
                .addValue("lng", located ? round(e.lng()) : null);
    }

    private static String items(List<ActivityRequests.Item> items) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ActivityRequests.Item i : items) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("shop", i.shopId().toString());
            m.put("dish", i.dishId() == null ? null : i.dishId().toString());
            m.put("position", i.position());
            out.add(m);
        }
        return JSON.writeValueAsString(out);
    }

    /** Three decimals is about 110 m: enough to know the neighbourhood, not the door. */
    static double round(double degrees) {
        return Math.round(degrees * 1000) / 1000.0;
    }

    /** Removes events older than the retention period, a slice at a time; returns how many went. */
    @Transactional
    public int purgeOlderThan(Duration retention) {
        Instant cutoff = clock.instant().minus(retention).truncatedTo(ChronoUnit.SECONDS);
        return jdbc.sql("""
                delete from activity.events where id in (
                    select id from activity.events where received_at < :cutoff limit 10000)""")
                .param("cutoff", java.sql.Timestamp.from(cutoff)).update();
    }
}
