package com.bonbon.backend.commerce.order.services.impl;

import com.bonbon.backend.commerce.order.services.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.geo.GeocodingUnavailableException;
import com.bonbon.backend.shared.geo.RoutePlanner;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import com.bonbon.backend.shared.persistence.ActorType;
import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.services.ShopOrdersService;
import com.bonbon.backend.commerce.order.entity.Order;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import com.bonbon.backend.commerce.order.repository.OrderStatusHistoryRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A shop reading and moving its own orders (confirm-order.md, update-order-status.md, view-order-detail.md). */
@Service
class ShopOrdersServiceImpl implements ShopOrdersService {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_PAGE_SIZE = 100;
    /** Unpaid orders are not real orders yet, so a shop never sees them. */
    private static final EnumSet<OrderStatus> VISIBLE = EnumSet.complementOf(EnumSet.of(OrderStatus.PENDING_PAYMENT));
    /** The shop sees where the customer is only while it still has to get the food there. */
    private static final EnumSet<OrderStatus> ROUTABLE = EnumSet.of(OrderStatus.CONFIRMED, OrderStatus.PREPARING, OrderStatus.OUT_FOR_DELIVERY);

    private final OrderRepository orders;
    private final OrderStatusHistoryRepository history;
    private final OrderTransitions transitions;
    private final OrderSettings timers;
    private final SystemSettingsService settings;
    private final ShopOrderingService shops;
    private final RoutePlanner roads;
    private final RateLimiter rateLimiter;
    private final DeliveryProblemService problems;

    ShopOrdersServiceImpl(OrderRepository orders, OrderStatusHistoryRepository history, OrderTransitions transitions,
            OrderSettings timers, SystemSettingsService settings, ShopOrderingService shops, RoutePlanner roads, RateLimiter rateLimiter,
            DeliveryProblemService problems) {
        this.problems = problems;
        this.orders = orders;
        this.history = history;
        this.transitions = transitions;
        this.timers = timers;
        this.settings = settings;
        this.shops = shops;
        this.roads = roads;
        this.rateLimiter = rateLimiter;
    }

    @Override
    @Transactional(readOnly = true)
    public ShopOrderPage list(UUID vendorId, Collection<OrderStatus> statuses, LocalDate from, LocalDate to, boolean oldestFirst,
            int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang hoặc kích thước trang không hợp lệ.");
        }
        EnumSet<OrderStatus> wanted = statuses == null || statuses.isEmpty() ? EnumSet.copyOf(VISIBLE) : EnumSet.copyOf(statuses);
        wanted.retainAll(VISIBLE);
        if (wanted.isEmpty()) {
            return new ShopOrderPage(List.of(), page, size, 0);
        }
        Instant start = from == null ? Instant.EPOCH : from.atStartOfDay(VIETNAM).toInstant();
        Instant end = to == null ? Instant.parse("2999-01-01T00:00:00Z") : to.plusDays(1).atStartOfDay(VIETNAM).toInstant();
        Sort sort = oldestFirst ? Sort.by("placedAt").ascending() : Sort.by("placedAt").descending();
        var result = orders.findForVendor(vendorId, wanted, start, end, PageRequest.of(page, size, sort));

        List<UUID> ids = result.getContent().stream().map(Order::getId).toList();
        Map<UUID, List<String>> lines = new LinkedHashMap<>();
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : orders.linePreviews(ids)) {
                UUID id = (UUID) row[0];
                lines.computeIfAbsent(id, k -> new ArrayList<>()).add(row[2] + "× " + row[1]);
                counts.merge(id, (Integer) row[2], Integer::sum);
            }
        }
        Map<UUID, Integer> groups = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : orders.groupSizes(ids)) {
                groups.put((UUID) row[0], ((Number) row[1]).intValue());
            }
        }
        List<ShopOrderSummary> items = result.getContent().stream().map(o -> new ShopOrderSummary(o.getId(), o.getNumber(), o.getStatus(),
                o.getDeliveryName(), o.getGrandTotal(), counts.getOrDefault(o.getId(), 0),
                String.join(", ", lines.getOrDefault(o.getId(), List.of())), o.getPlacedAt(), responseDeadline(o), handoverDeadline(o), groups.get(o.getId()))).toList();
        return new ShopOrderPage(items, page, size, result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public ShopOrderDetail get(UUID vendorId, UUID orderId) {
        return detail(find(vendorId, orderId));
    }

    @Override
    @Transactional(readOnly = true)
    public DeliveryRoute route(UUID vendorId, UUID orderId) {
        Order order = find(vendorId, orderId);
        if (!ROUTABLE.contains(order.getStatus())) {
            throw BusinessException.conflict("ROUTE_NOT_AVAILABLE", "Chỉ xem được đường đi khi đơn đã nhận và chưa giao xong.")
                    .withProperty("status", order.getStatus().name());
        }
        if (!rateLimiter.tryAcquire("delivery_route:" + vendorId, settings.getInt("geo.delivery_route_per_shop_per_minute", 30), Duration.ofMinutes(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS", "Bạn thao tác quá nhanh, vui lòng thử lại sau.");
        }
        RoutePoint customer = new RoutePoint(order.getDeliveryLat(), order.getDeliveryLng());
        RoutePoint shop = shops.location(vendorId).map(l -> new RoutePoint(l.lat(), l.lng())).orElse(null);
        if (shop == null) {
            return new DeliveryRoute(null, customer, null, null, List.of());
        }
        try {
            List<RoutePlanner.Route> found = roads.routes(new RoutePlanner.Point(shop.lat(), shop.lng()),
                    new RoutePlanner.Point(customer.lat(), customer.lng()), true);
            if (!found.isEmpty()) {
                RoutePlanner.Route best = found.get(0);
                return new DeliveryRoute(shop, customer, best.distanceKm(), best.durationMinutes(),
                        best.path().stream().map(p -> new RoutePoint(p.lat(), p.lng())).toList());
            }
        } catch (GeocodingUnavailableException e) {
            // The map still shows both points; the shop can open its own maps app for the way.
        }
        return new DeliveryRoute(shop, customer, null, null, List.of());
    }

    @Override
    @Transactional
    public ShopOrderDetail transition(UUID vendorId, UUID orderId, OrderStatus to, String reason, ActorType actorType, UUID actorId) {
        Order order = find(vendorId, orderId);
        if (order.getStatus() == OrderStatus.PENDING_PAYMENT) {
            throw BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng.");
        }
        transitions.move(order, to, actorType, actorId, reason);
        return detail(orders.findById(orderId).orElseThrow());
    }

    // --- internals

    private Order find(UUID vendorId, UUID orderId) {
        return orders.findByIdAndVendorId(orderId, vendorId)
                .filter(o -> o.getStatus() != OrderStatus.PENDING_PAYMENT)
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "Không tìm thấy đơn hàng."));
    }

    /** A new order auto-rejects if the shop stays silent; the countdown is shown while it waits. */
    private Instant responseDeadline(Order o) {
        return o.getStatus() == OrderStatus.PLACED ? o.getPlacedAt().plus(timers.sellerResponse()) : null;
    }

    /** From confirmation until it leaves the kitchen. */
    private Instant handoverDeadline(Order o) {
        boolean waiting = o.getStatus() == OrderStatus.CONFIRMED || o.getStatus() == OrderStatus.PREPARING;
        return waiting && o.getConfirmedAt() != null ? o.getConfirmedAt().plus(timers.handover()) : null;
    }

    private ShopOrderDetail detail(Order o) {
        // Masked once finished and the report window has passed, unless a case is still open (view-order-detail.md).
        Duration window = Duration.ofHours(settings.getLong("incident.report_window_hours", 24));
        boolean masked = o.getStatus().isTerminal() && !o.isIncidentHold() && o.getFinishedAt() != null
                && o.getFinishedAt().plus(window).isBefore(Instant.now());
        List<Line> lines = o.getItems().stream().map(i -> new Line(i.getName(), i.getQuantity(), i.getUnitPrice(), i.getLineTotal(), i.getNote(),
                i.getOptions().stream().map(op -> new LineOption(op.getGroupName(), op.getOptionName(), op.getPriceDelta())).toList(),
                i.getMenuItemId(), i.getMemberName())).toList();
        List<Step> timeline = history.findByOrderIdOrderByCreatedAtAsc(o.getId()).stream().map(h -> new Step(h.getFromStatus(), h.getToStatus(),
                switch (h.getActedByType()) {
                    case CUSTOMER -> "CUSTOMER";
                    case SHOP_ACCOUNT -> "SHOP";
                    case ADMIN -> "ADMIN";
                    case SYSTEM, DEVELOPER -> "SYSTEM";
                }, h.getReason(), h.getCreatedAt())).toList();
        return new ShopOrderDetail(o.getId(), o.getNumber(), o.getStatus(), o.getPaymentMethod(), o.getPaymentStatus(), o.getDeliveryName(),
                masked ? maskPhone(o.getDeliveryPhone()) : o.getDeliveryPhone(),
                masked ? "Địa chỉ đã được ẩn sau khi đơn hoàn tất." : o.getDeliveryAddress(), o.getNote(), masked, lines,
                new Totals(o.getItemsTotal(), o.getDiscount(), o.getDeliveryFee(), o.getGrandTotal()), o.getPlacedAt(), responseDeadline(o),
                handoverDeadline(o), timeline, problems.watchOf(o, java.time.Instant.now()));
    }

    /** 0901234678 becomes 090xxxx678. */
    static String maskPhone(String phone) {
        if (phone == null || phone.length() <= 6) {
            return "xxx";
        }
        return phone.substring(0, 3) + "x".repeat(phone.length() - 6) + phone.substring(phone.length() - 3);
    }
}
