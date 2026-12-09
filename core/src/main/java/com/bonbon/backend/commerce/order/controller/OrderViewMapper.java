package com.bonbon.backend.commerce.order.controller;

import java.util.List;

import com.bonbon.backend.commerce.order.dto.OrderViews;
import com.bonbon.backend.commerce.order.services.CourierTrackingService;
import com.bonbon.backend.commerce.order.services.ShopOrdersService;

/** A shop reads orders through the same shapes a customer does: the shop's own view, laid into {@link OrderViews}. */
final class OrderViewMapper {

    private OrderViewMapper() {
    }

    static OrderViews.Page of(ShopOrdersService.ShopOrderPage page) {
        List<OrderViews.Summary> items = page.items().stream().map(s -> new OrderViews.Summary(s.id(), s.number(), s.status(), null,
                s.grandTotal(), s.itemCount(), s.itemsPreview(), s.placedAt(), null, null, s.customerName(), s.responseDeadline(),
                s.handoverDeadline(), s.groupSize())).toList();
        return new OrderViews.Page(items, page.page(), page.size(), page.total());
    }

    static OrderViews.DeliveryRoute of(ShopOrdersService.DeliveryRoute r) {
        return new OrderViews.DeliveryRoute(point(r.shop()), point(r.customer()), r.distanceKm(), r.durationMinutes(),
                r.path().stream().map(OrderViewMapper::point).toList());
    }

    static OrderViews.CourierTrack of(CourierTrackingService.Track t) {
        var c = t.courier();
        return new OrderViews.CourierTrack(c == null ? null : new OrderViews.CourierPosition(c.lat(), c.lng(), c.at()),
                t.shop() == null ? null : new OrderViews.MapPoint(t.shop().lat(), t.shop().lng()),
                new OrderViews.MapPoint(t.destination().lat(), t.destination().lng()), t.distanceKm(), t.durationMinutes(),
                t.path().stream().map(p -> new OrderViews.MapPoint(p.lat(), p.lng())).toList());
    }

    private static OrderViews.MapPoint point(ShopOrdersService.RoutePoint p) {
        return p == null ? null : new OrderViews.MapPoint(p.lat(), p.lng());
    }

    static OrderViews.Detail of(ShopOrdersService.ShopOrderDetail d) {
        List<OrderViews.Line> lines = d.items().stream().map(l -> new OrderViews.Line(null, l.menuItemId(), l.name(), l.quantity(),
                l.unitPrice(), l.lineTotal(), l.note(),
                l.options().stream().map(o -> new OrderViews.Option(o.group(), o.name(), o.priceDelta())).toList(), l.orderedBy())).toList();
        long people = d.items().stream().map(ShopOrdersService.Line::orderedBy).filter(java.util.Objects::nonNull).distinct().count();
        List<OrderViews.Step> timeline = d.timeline().stream().map(s -> new OrderViews.Step(s.from(), s.to(), s.by(), s.reason(), s.at())).toList();
        ShopOrdersService.Totals t = d.totals();
        return new OrderViews.Detail(d.id(), d.number(), d.status(), d.paymentMethod(), d.paymentStatus(), null,
                new OrderViews.Delivery(d.customerName(), d.customerPhone(), d.deliveryAddress(), d.note()), lines,
                new OrderViews.Totals(t.itemsTotal(), t.discount(), t.deliveryFee(), t.grandTotal()), d.placedAt(), timeline, null, null, null,
                d.responseDeadline(), d.handoverDeadline(), d.contactMasked(), OrderViews.DeliveryWatch.of(d.deliveryWatch()),
                people > 0 ? new OrderViews.Group(null, (int) people, false, true) : null);
    }
}
