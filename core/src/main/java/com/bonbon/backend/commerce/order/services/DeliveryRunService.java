package com.bonbon.backend.commerce.order.services;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.geo.GeoDistance;
import com.bonbon.backend.shared.geo.GeocodingUnavailableException;
import com.bonbon.backend.shared.geo.RoutePlanner;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A shop's delivery runs (owner 2026-12-09; flows/order/order-batching.md): several of its orders taken out together. The shop
 * decides; the system suggests nearby orders, orders the stops by the shortest road and says how late each stop would be. A stop's
 * expected time is the way to it plus {@link OrderSettings#runStopMinutes()} for every stop so far, never later than
 * {@link OrderSettings#runMaxMinutes()} (later than that is late). {@code OK} up to {@link OrderSettings#runTightMinutes()},
 * {@code TIGHT} up to the maximum, {@code LATE} beyond; a run with a non-OK stop needs the shop's acknowledgement.
 */
@Service
public class DeliveryRunService {

    static final double NEAR_KM = 0.15;
    static final int ADVISED_SIZE = 4;
    static final int MAX_SUGGESTIONS = 5;
    private static final int KEPT_LEGS = 5000;

    /** Road minutes of recently planned legs, oldest dropped first. */
    private final Map<String, Double> legs = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Double> eldest) {
            return size() > KEPT_LEGS;
        }
    };

    private final JdbcClient jdbc;
    private final OrderRepository orders;
    private final ShopOrderingService shops;
    private final RoutePlanner roads;
    private final OrderSettings settings;
    private final OrderTransitions transitions;
    private final CourierTrackingService courier;

    DeliveryRunService(JdbcClient jdbc, OrderRepository orders, ShopOrderingService shops, RoutePlanner roads, OrderSettings settings,
            OrderTransitions transitions, CourierTrackingService courier) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.shops = shops;
        this.roads = roads;
        this.settings = settings;
        this.transitions = transitions;
        this.courier = courier;
    }

    @Schema(name = "DeliveryRunStop")
    public record Stop(int stop, UUID orderId, long number, OrderStatus status, String customerName, String address, double lat, double lng,
            @Schema(description = "Phút từ lúc ra giao tới điểm này (chưa chặn trần); vắng khi chuyến đã bắt đầu.") Integer etaMinutes,
            @Schema(description = "Phút dự kiến đã hứa với khách (không quá trần).") Integer expectedMinutes,
            @Schema(description = "`OK`, `TIGHT` (sát giờ) hoặc `LATE` (sẽ bị tính trễ); vắng khi chuyến đã bắt đầu.") String risk) {
    }

    @Schema(name = "DeliveryRun")
    public record Run(UUID id, String status, Instant createdAt, Instant startedAt, Instant finishedAt, List<Stop> stops,
            @Schema(description = "Lời khuyên mềm, vd quá 4 đơn.") String advice,
            @Schema(description = "Các cảnh báo cần đọc: điểm sát giờ, sẽ trễ, đơn khác bị muộn thêm.") List<String> warnings) {
    }

    @Schema(name = "DeliveryRunSuggestion")
    public record Suggestion(List<UUID> orderIds, List<Long> numbers, int maxEtaMinutes) {
    }

    // --- suggestions

    @Transactional(readOnly = true)
    public List<Suggestion> suggestions(CurrentPrincipal caller) {
        UUID vendorId = vendorOf(caller);
        record Row(UUID id, long number, double lat, double lng) {
        }
        List<Row> rows = jdbc.sql("""
                select id, number, delivery_lat as lat, delivery_lng as lng from ordering.orders
                where vendor_id = :v and status = 'PREPARING' and delivery_run_id is null and delivery_lat is not null
                order by placed_at limit 40""").param("v", vendorId).query(Row.class).list();
        Set<UUID> used = new HashSet<>();
        List<Suggestion> out = new ArrayList<>();
        for (Row seed : rows) {
            if (used.contains(seed.id()) || out.size() >= MAX_SUGGESTIONS) {
                continue;
            }
            List<Row> group = new ArrayList<>(List.of(seed));
            for (Row r : rows) {
                if (r != seed && !used.contains(r.id()) && GeoDistance.haversineKm(seed.lat(), seed.lng(), r.lat(), r.lng()) <= NEAR_KM) {
                    group.add(r);
                }
            }
            if (group.size() < 2) {
                continue;
            }
            List<Order> loaded = new ArrayList<>();
            for (Row r : group) {
                orders.findById(r.id()).ifPresent(loaded::add);
            }
            List<Stop> plan = plan(vendorId, loaded, false);
            // only suggest what fits comfortably: drop the last stops until every one is OK
            while (plan.size() > 1 && plan.stream().anyMatch(s -> !"OK".equals(s.risk()))) {
                UUID last = plan.get(plan.size() - 1).orderId();
                loaded.removeIf(o -> o.getId().equals(last));
                plan = plan(vendorId, loaded, true);
            }
            if (plan.size() >= 2) {
                out.add(new Suggestion(plan.stream().map(Stop::orderId).toList(), plan.stream().map(Stop::number).toList(),
                        plan.stream().mapToInt(s -> s.etaMinutes()).max().orElse(0)));
                plan.forEach(s -> used.add(s.orderId()));
            }
        }
        return out;
    }

    // --- create and change

    @Transactional
    public Run create(CurrentPrincipal caller, List<UUID> orderIds, boolean ordered, boolean acknowledge) {
        UUID vendorId = vendorOf(caller);
        List<Order> chosen = load(vendorId, orderIds, null);
        UUID id = UUID.randomUUID();
        List<Stop> plan = plan(vendorId, chosen, ordered);
        requireAcknowledged(plan, acknowledge);
        jdbc.sql("insert into ordering.delivery_runs (id, vendor_id, status, created_by) values (:i, :v, 'PLANNED', :c)")
                .param("i", id).param("v", vendorId).param("c", caller.id()).update();
        assign(id, plan);
        return view(vendorId, id, List.of());
    }

    @Transactional
    public Run setStops(CurrentPrincipal caller, UUID runId, List<UUID> orderIds, boolean ordered, boolean acknowledge) {
        UUID vendorId = vendorOf(caller);
        requirePlanned(vendorId, runId);
        List<Stop> before = plan(vendorId, runOrders(runId), true);
        List<Order> chosen = load(vendorId, orderIds, runId);
        List<Stop> plan = plan(vendorId, chosen, ordered);
        List<String> notes = new ArrayList<>();
        Map<UUID, Integer> was = new LinkedHashMap<>();
        before.forEach(s -> was.put(s.orderId(), s.etaMinutes()));
        for (Stop s : plan) {
            Integer old = was.get(s.orderId());
            if (old != null && s.etaMinutes() > old) {
                notes.add("Thay đổi này làm đơn #" + s.number() + " dự kiến muộn thêm " + (s.etaMinutes() - old) + " phút.");
            }
        }
        requireAcknowledged(plan, acknowledge || plan.stream().allMatch(s -> "OK".equals(s.risk())));
        jdbc.sql("update ordering.orders set delivery_run_id = null, run_stop = null where delivery_run_id = :r").param("r", runId).update();
        assign(runId, plan);
        return view(vendorId, runId, notes);
    }

    @Transactional(readOnly = true)
    public Run get(CurrentPrincipal caller, UUID runId) {
        return view(vendorOf(caller), runId, List.of());
    }

    @Transactional(readOnly = true)
    public List<Run> active(CurrentPrincipal caller) {
        UUID vendorId = vendorOf(caller);
        List<UUID> ids = jdbc.sql("select id from ordering.delivery_runs where vendor_id = :v and status in ('PLANNED', 'OUT') order by created_at desc limit 20")
                .param("v", vendorId).query(UUID.class).list();
        return ids.stream().map(i -> view(vendorId, i, List.of())).toList();
    }

    @Transactional
    public Run cancel(CurrentPrincipal caller, UUID runId) {
        UUID vendorId = vendorOf(caller);
        requirePlanned(vendorId, runId);
        jdbc.sql("update ordering.orders set delivery_run_id = null, run_stop = null where delivery_run_id = :r").param("r", runId).update();
        jdbc.sql("update ordering.delivery_runs set status = 'CANCELLED', finished_at = now() where id = :r").param("r", runId).update();
        return view(vendorId, runId, List.of());
    }

    // --- on the road

    /** All the orders go out together; each stop is promised the time worked out for it now. */
    @Transactional
    public Run start(CurrentPrincipal caller, UUID runId) {
        UUID vendorId = vendorOf(caller);
        requirePlanned(vendorId, runId);
        List<Order> inRun = runOrders(runId);
        for (Order o : inRun) {
            if (o.getStatus() != OrderStatus.PREPARING) {
                throw BusinessException.conflict("ORDER_NOT_READY", "Đơn #" + o.getNumber() + " chưa làm xong, chưa thể đi chuyến này.")
                        .withProperty("orderNumber", o.getNumber());
            }
        }
        List<Stop> plan = plan(vendorId, inRun, true);
        for (Order o : inRun) {
            transitions.move(o, OrderStatus.OUT_FOR_DELIVERY, caller.actorType(), caller.id(), null);
        }
        for (Stop s : plan) {
            jdbc.sql("update ordering.orders set run_expected_minutes = :m where id = :o").param("m", s.expectedMinutes()).param("o", s.orderId()).update();
        }
        jdbc.sql("update ordering.delivery_runs set status = 'OUT', started_at = now() where id = :r").param("r", runId).update();
        return view(vendorId, runId, List.of());
    }

    /** One position for the whole run, kept for every order still on its way. */
    @Transactional(readOnly = true)
    public void reportCourier(CurrentPrincipal caller, UUID runId, double lat, double lng, Instant now) {
        UUID vendorId = vendorOf(caller);
        requireRun(vendorId, runId);
        for (Order o : runOrders(runId)) {
            if (o.getStatus() == OrderStatus.OUT_FOR_DELIVERY) {
                courier.report(vendorId, o.getId(), lat, lng, now);
            }
        }
    }

    @Transactional
    public Run delivered(CurrentPrincipal caller, UUID runId, UUID orderId) {
        UUID vendorId = vendorOf(caller);
        requireRun(vendorId, runId);
        Order order = runOrders(runId).stream().filter(o -> o.getId().equals(orderId)).findFirst()
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_IN_RUN", "Đơn này không thuộc chuyến."));
        transitions.move(order, OrderStatus.DELIVERED, caller.actorType(), caller.id(), null);
        return view(vendorId, runId, List.of());
    }

    // --- internals

    private List<Stop> plan(UUID vendorId, List<Order> chosen, boolean ordered) {
        var shop = shops.location(vendorId).orElseThrow(() -> BusinessException.conflict("SHOP_LOCATION_MISSING", "Quán chưa có vị trí trên bản đồ."));
        RoutePlanner.Point from = new RoutePlanner.Point(shop.lat(), shop.lng());
        List<Order> sequence = new ArrayList<>(chosen);
        if (!ordered && sequence.size() > 1) {
            try {
                List<RoutePlanner.Point> points = new ArrayList<>();
                points.add(from);
                sequence.forEach(o -> points.add(new RoutePlanner.Point(o.getDeliveryLat(), o.getDeliveryLng())));
                List<Integer> order = roads.optimize(points).order();
                List<Order> sorted = new ArrayList<>();
                for (int idx : order) {
                    if (idx > 0) {
                        sorted.add(sequence.get(idx - 1));
                    }
                }
                if (sorted.size() == sequence.size()) {
                    sequence = sorted;
                }
            } catch (GeocodingUnavailableException e) {
                // keep the order they were chosen in; the shop can still drag the stops
            }
        }
        int dwell = settings.runStopMinutes();
        int max = settings.runMaxMinutes();
        int tight = settings.runTightMinutes();
        List<Stop> stops = new ArrayList<>();
        RoutePlanner.Point prev = from;
        double travel = 0;
        int k = 0;
        for (Order o : sequence) {
            k++;
            RoutePlanner.Point here = new RoutePlanner.Point(o.getDeliveryLat(), o.getDeliveryLng());
            travel += minutes(prev, here);
            prev = here;
            int eta = (int) Math.ceil(travel + (double) dwell * k);
            String risk = eta <= tight ? "OK" : eta <= max ? "TIGHT" : "LATE";
            stops.add(new Stop(k, o.getId(), o.getNumber(), o.getStatus(), o.getDeliveryName(), o.getDeliveryAddress(), here.lat(), here.lng(),
                    eta, Math.min(eta, max), risk));
        }
        return stops;
    }

    /**
     * Road minutes between two points. A run's stops are planned again on every look at it, so each leg is kept for a while (points
     * rounded to about a metre); the road between two places does not change within a shift.
     */
    private double minutes(RoutePlanner.Point a, RoutePlanner.Point b) {
        String key = Math.round(a.lat() * 1e5) + ":" + Math.round(a.lng() * 1e5) + ">" + Math.round(b.lat() * 1e5) + ":" + Math.round(b.lng() * 1e5);
        synchronized (legs) {
            Double known = legs.get(key);
            if (known != null) {
                return known;
            }
        }
        double found = GeoDistance.haversineKm(a.lat(), a.lng(), b.lat(), b.lng()) * 3;
        try {
            List<RoutePlanner.Route> routes = roads.routes(a, b);
            if (!routes.isEmpty()) {
                found = routes.get(0).durationMinutes();
            }
        } catch (GeocodingUnavailableException e) {
            return found; // a straight line at a city speed, not kept: the road may answer next time
        }
        synchronized (legs) {
            legs.put(key, found);
        }
        return found;
    }

    private void requireAcknowledged(List<Stop> plan, boolean acknowledge) {
        if (acknowledge) {
            return;
        }
        for (Stop s : plan) {
            if (!"OK".equals(s.risk())) {
                String what = "LATE".equals(s.risk()) ? "sẽ bị tính trễ, khách được huỷ miễn phí" : "sát giờ hẹn";
                throw BusinessException.conflict("RUN_RISK_UNCONFIRMED", "Đơn #" + s.number() + " (điểm " + s.stop() + ") dự kiến " + s.etaMinutes()
                        + " phút: " + what + ". Gửi lại với acknowledgeRisk=true nếu vẫn gom.").withProperty("orderNumber", s.number());
            }
        }
    }

    private List<Order> load(UUID vendorId, List<UUID> ids, UUID runAllowed) {
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "DUPLICATE_ORDER", "Một đơn xuất hiện hai lần.");
        }
        if (ids.size() < 2) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "RUN_TOO_SMALL", "Chuyến giao cần ít nhất 2 đơn.");
        }
        List<Order> out = new ArrayList<>();
        for (UUID id : ids) {
            Order o = orders.findByIdAndVendorId(id, vendorId).filter(x -> x.getStatus() != OrderStatus.PENDING_PAYMENT)
                    .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
            if (o.getStatus() != OrderStatus.CONFIRMED && o.getStatus() != OrderStatus.PREPARING) {
                throw BusinessException.conflict("ORDER_NOT_RUNNABLE", "Đơn #" + o.getNumber() + " không ở trạng thái có thể gom.").withProperty("status", o.getStatus().name());
            }
            UUID in = jdbc.sql("select delivery_run_id from ordering.orders where id = :o").param("o", id).query(UUID.class).optional().orElse(null);
            if (in != null && !in.equals(runAllowed)) {
                throw BusinessException.conflict("ORDER_IN_RUN", "Đơn #" + o.getNumber() + " đã nằm trong một chuyến khác.");
            }
            out.add(o);
        }
        return out;
    }

    private void assign(UUID runId, List<Stop> plan) {
        for (Stop s : plan) {
            jdbc.sql("update ordering.orders set delivery_run_id = :r, run_stop = :k where id = :o").param("r", runId).param("k", s.stop())
                    .param("o", s.orderId()).update();
        }
    }

    private List<Order> runOrders(UUID runId) {
        List<UUID> ids = jdbc.sql("select id from ordering.orders where delivery_run_id = :r order by run_stop").param("r", runId).query(UUID.class).list();
        List<Order> out = new ArrayList<>();
        ids.forEach(i -> orders.findById(i).ifPresent(out::add));
        return out;
    }

    private String requireRun(UUID vendorId, UUID runId) {
        return jdbc.sql("select status from ordering.delivery_runs where id = :r and vendor_id = :v").param("r", runId).param("v", vendorId)
                .query(String.class).optional().orElseThrow(() -> BusinessException.notFound("RUN_NOT_FOUND", "Không tìm thấy chuyến giao."));
    }

    private void requirePlanned(UUID vendorId, UUID runId) {
        String status = requireRun(vendorId, runId);
        if (!"PLANNED".equals(status)) {
            throw BusinessException.conflict("RUN_NOT_PLANNED", "Chuyến đã bắt đầu hoặc đã kết thúc.").withProperty("status", status);
        }
    }

    private Run view(UUID vendorId, UUID runId, List<String> extraWarnings) {
        String status = requireRun(vendorId, runId);
        record Head(Instant createdAt, Instant startedAt, Instant finishedAt) {
        }
        List<Order> inRun = runOrders(runId);
        if ("OUT".equals(status) && inRun.stream().allMatch(o -> o.getStatus() != OrderStatus.OUT_FOR_DELIVERY)) {
            jdbc.sql("update ordering.delivery_runs set status = 'DONE', finished_at = now() where id = :r and status = 'OUT'").param("r", runId).update();
            status = "DONE";
        }
        Head head = jdbc.sql("select created_at, started_at, finished_at from ordering.delivery_runs where id = :r").param("r", runId)
                .query((rs, n) -> new Head(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant(),
                        rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toInstant())).single();
        List<String> warnings = new ArrayList<>(extraWarnings);
        List<Stop> stops;
        if ("PLANNED".equals(status) && !inRun.isEmpty()) {
            stops = plan(vendorId, inRun, true);
            for (Stop s : stops) {
                if ("TIGHT".equals(s.risk())) {
                    warnings.add("Đơn #" + s.number() + " (điểm " + s.stop() + ") dự kiến " + s.etaMinutes() + " phút: sát giờ hẹn.");
                } else if ("LATE".equals(s.risk())) {
                    warnings.add("Đơn #" + s.number() + " (điểm " + s.stop() + ") dự kiến " + s.etaMinutes() + " phút: sẽ bị tính trễ, khách được huỷ miễn phí.");
                }
            }
        } else {
            Map<UUID, Integer> minutes = new LinkedHashMap<>();
            jdbc.sql("select id, run_expected_minutes from ordering.orders where delivery_run_id = :r").param("r", runId)
                    .query((rs, n) -> {
                        minutes.put(rs.getObject(1, UUID.class), (Integer) rs.getObject(2));
                        return 0;
                    }).list();
            stops = new ArrayList<>();
            int k = 0;
            for (Order o : inRun) {
                k++;
                stops.add(new Stop(k, o.getId(), o.getNumber(), o.getStatus(), o.getDeliveryName(), o.getDeliveryAddress(), o.getDeliveryLat(),
                        o.getDeliveryLng(), null, minutes.get(o.getId()), null));
            }
        }
        String advice = stops.size() > ADVISED_SIZE
                ? "Chuyến có " + stops.size() + " đơn; nên giao tối đa khoảng " + ADVISED_SIZE + " đơn mỗi chuyến để đồ ăn không nguội." : null;
        return new Run(runId, status, head.createdAt(), head.startedAt(), head.finishedAt(), stops, advice, warnings);
    }

    private UUID vendorOf(CurrentPrincipal caller) {
        return shops.operatingVendorOwnedBy(caller.id()).orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_APPROVED",
                "Bạn chưa có cửa hàng được duyệt."));
    }
}
