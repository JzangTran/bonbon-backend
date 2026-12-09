package com.bonbon.backend.commerce.order.services.impl;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.events.CourierMoved;
import com.bonbon.backend.commerce.order.events.OrderStatusChanged;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.commerce.order.services.CourierTrackingService;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.geo.GeoDistance;
import com.bonbon.backend.shared.geo.GeocodingUnavailableException;
import com.bonbon.backend.shared.geo.RoutePlanner;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the latest position per order in Redis ({@link #POSITION_TTL}) and the road route to the customer ({@link #ROUTE_TTL}).
 * The route is asked of OSRM once, from the shop or from the first position, and again only when the courier is more than
 * {@link #OFF_ROUTE_KM} from it, at most {@link #ROUTES_PER_MINUTE} times a minute per order; what is left of it and of its time
 * is worked out from the courier's place along it, so a position report never calls anything outside.
 */
@Service
class CourierTrackingServiceImpl implements CourierTrackingService {

    static final Duration POSITION_TTL = Duration.ofMinutes(2);
    static final Duration ROUTE_TTL = Duration.ofHours(3);
    static final double OFF_ROUTE_KM = 0.1;
    private static final int REPORTS_PER_MINUTE = 30;
    private static final int ROUTES_PER_MINUTE = 2;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final OrderRepository orders;
    private final ShopOrderingService shops;
    private final RoutePlanner roads;
    private final StringRedisTemplate redis;
    private final RateLimiter rateLimiter;
    private final ApplicationEventPublisher events;

    CourierTrackingServiceImpl(OrderRepository orders, ShopOrderingService shops, RoutePlanner roads, StringRedisTemplate redis,
            RateLimiter rateLimiter, ApplicationEventPublisher events) {
        this.orders = orders;
        this.shops = shops;
        this.roads = roads;
        this.redis = redis;
        this.rateLimiter = rateLimiter;
        this.events = events;
    }

    /** What Redis keeps of a route: kilometres, minutes, and the points as [lat, lng]. */
    record CachedRoute(double distanceKm, double durationMinutes, List<double[]> path) {
    }

    @Override
    @Transactional(readOnly = true)
    public void report(UUID vendorId, UUID orderId, double lat, double lng, Instant now) {
        Order order = orders.findByIdAndVendorId(orderId, vendorId)
                .filter(o -> o.getStatus() != OrderStatus.PENDING_PAYMENT)
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
        requireDelivering(order);
        if (!rateLimiter.tryAcquire("courier-report:" + orderId, REPORTS_PER_MINUTE, Duration.ofMinutes(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS", "Gửi vị trí quá dày, vui lòng thử lại sau.");
        }
        redis.opsForValue().set(positionKey(orderId), lat + "," + lng + "," + now.toEpochMilli(), POSITION_TTL);
        redis.opsForValue().set(seenKey(orderId), Long.toString(now.toEpochMilli()), ROUTE_TTL);
        events.publishEvent(new CourierMoved(orderId, order.getCustomerId(), lat, lng, now));
    }

    @Override
    @Transactional(readOnly = true)
    public Track track(UUID customerId, UUID orderId, Instant now) {
        Order order = orders.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
        if (!TRACKABLE.contains(order.getStatus())) {
            throw BusinessException.conflict("COURIER_NOT_AVAILABLE", "Đơn đã kết thúc, không còn theo dõi trên bản đồ.")
                    .withProperty("status", order.getStatus().name());
        }
        Point destination = new Point(order.getDeliveryLat(), order.getDeliveryLng());
        Point shop = shops.location(order.getVendorId()).map(l -> new Point(l.lat(), l.lng())).orElse(null);
        // before it leaves the shop there is no courier: the map shows the shop, the drop-off and the road between them
        Courier courier = order.getStatus() == OrderStatus.OUT_FOR_DELIVERY ? position(orderId) : null;
        Point origin = courier != null ? new Point(courier.lat(), courier.lng()) : shop;
        if (origin == null) {
            return new Track(null, null, destination, null, null, List.of());
        }

        CachedRoute route = cachedRoute(orderId);
        if (route == null || (courier != null && offRoute(origin, route) > OFF_ROUTE_KM)) {
            CachedRoute fresh = freshRoute(orderId, origin, destination);
            route = fresh != null ? fresh : route;
        }
        if (route == null) {
            return new Track(courier, shop, destination, null, null, List.of());
        }

        // what is left: from the courier to the nearest point of the route, then along it
        List<double[]> path = route.path().isEmpty() ? List.of(new double[] {destination.lat(), destination.lng()}) : route.path();
        int nearest = nearest(origin, path);
        double left = GeoDistance.haversineKm(origin.lat(), origin.lng(), path.get(nearest)[0], path.get(nearest)[1]) + length(path, nearest);
        double whole = route.path().isEmpty() ? left : length(path, 0);
        double share = whole <= 0 ? 0 : Math.min(1, left / whole);
        List<Point> way = new ArrayList<>();
        way.add(origin);
        path.subList(nearest, path.size()).forEach(p -> way.add(new Point(p[0], p[1])));
        return new Track(courier, shop, destination, round(route.distanceKm() * share), round(route.durationMinutes() * share), way);
    }

    @Override
    public java.util.Optional<Instant> lastSeen(UUID orderId) {
        String value = redis.opsForValue().get(seenKey(orderId));
        return value == null ? java.util.Optional.empty() : java.util.Optional.of(Instant.ofEpochMilli(Long.parseLong(value)));
    }

    /** Once the order is delivered, cancelled or given up on, where the courier was is forgotten. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onStatusChanged(OrderStatusChanged event) {
        if (event.to() != null && event.to().isTerminal()) {
            redis.delete(List.of(positionKey(event.orderId()), routeKey(event.orderId()), seenKey(event.orderId())));
        }
    }

    // --- internals

    /** From placing it until it arrives, the customer follows the order on a map. */
    private static final java.util.Set<OrderStatus> TRACKABLE = java.util.EnumSet.of(OrderStatus.PENDING_PAYMENT, OrderStatus.PLACED,
            OrderStatus.CONFIRMED, OrderStatus.PREPARING, OrderStatus.OUT_FOR_DELIVERY);

    private static void requireDelivering(Order order) {
        if (order.getStatus() != OrderStatus.OUT_FOR_DELIVERY) {
            throw BusinessException.conflict("COURIER_NOT_AVAILABLE", "Chỉ theo dõi được vị trí khi đơn đang được giao.")
                    .withProperty("status", order.getStatus().name());
        }
    }

    private Courier position(UUID orderId) {
        String value = redis.opsForValue().get(positionKey(orderId));
        if (value == null) {
            return null;
        }
        String[] parts = value.split(",");
        return new Courier(Double.parseDouble(parts[0]), Double.parseDouble(parts[1]), Instant.ofEpochMilli(Long.parseLong(parts[2])));
    }

    private CachedRoute cachedRoute(UUID orderId) {
        String value = redis.opsForValue().get(routeKey(orderId));
        if (value == null) {
            return null;
        }
        try {
            return JSON.readValue(value, CachedRoute.class);
        } catch (JacksonException e) {
            return null;
        }
    }

    private CachedRoute freshRoute(UUID orderId, Point from, Point to) {
        if (!rateLimiter.tryAcquire("courier-route:" + orderId, ROUTES_PER_MINUTE, Duration.ofMinutes(1))) {
            return null;
        }
        try {
            List<RoutePlanner.Route> found = roads.routes(new RoutePlanner.Point(from.lat(), from.lng()), new RoutePlanner.Point(to.lat(), to.lng()), true);
            if (found.isEmpty()) {
                return null;
            }
            RoutePlanner.Route best = found.get(0);
            CachedRoute route = new CachedRoute(best.distanceKm(), best.durationMinutes(),
                    best.path().stream().map(p -> new double[] {p.lat(), p.lng()}).toList());
            redis.opsForValue().set(routeKey(orderId), JSON.writeValueAsString(route), ROUTE_TTL);
            return route;
        } catch (GeocodingUnavailableException e) {
            return null;   // the map still shows the points; the way comes on a later read
        }
    }

    private static double offRoute(Point at, CachedRoute route) {
        if (route.path().isEmpty()) {
            return 0;
        }
        double[] p = route.path().get(nearest(at, route.path()));
        return GeoDistance.haversineKm(at.lat(), at.lng(), p[0], p[1]);
    }

    /** The point of the route closest to {@code at}; a later one wins a tie, so a courier at a corner is not sent back. */
    private static int nearest(Point at, List<double[]> path) {
        int best = 0;
        double bestKm = Double.MAX_VALUE;
        for (int i = 0; i < path.size(); i++) {
            double km = GeoDistance.haversineKm(at.lat(), at.lng(), path.get(i)[0], path.get(i)[1]);
            if (km <= bestKm) {
                best = i;
                bestKm = km;
            }
        }
        return best;
    }

    /** Along the route from point {@code from} to its end. */
    private static double length(List<double[]> path, int from) {
        double km = 0;
        for (int i = from; i + 1 < path.size(); i++) {
            km += GeoDistance.haversineKm(path.get(i)[0], path.get(i)[1], path.get(i + 1)[0], path.get(i + 1)[1]);
        }
        return km;
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private static String positionKey(UUID orderId) {
        return "courier:position:" + orderId;
    }

    private static String seenKey(UUID orderId) {
        return "courier:seen:" + orderId;
    }

    private static String routeKey(UUID orderId) {
        return "courier:route:" + orderId;
    }
}
