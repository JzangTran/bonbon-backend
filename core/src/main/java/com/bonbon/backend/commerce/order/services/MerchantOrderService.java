package com.bonbon.backend.commerce.order.services;

import java.time.LocalDate;
import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.services.ShopOrdersService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Works out which shop the caller acts for, then hands the order work to the order module. */
@Service
public class MerchantOrderService {

    private final ShopOrderingService shops;
    private final ShopOrdersService orders;
    private final CourierTrackingService courier;
    private final DeliveryProblemService problems;

    MerchantOrderService(ShopOrderingService shops, ShopOrdersService orders, CourierTrackingService courier, DeliveryProblemService problems) {
        this.shops = shops;
        this.orders = orders;
        this.courier = courier;
        this.problems = problems;
    }

    /** The shop says the order is held up on the way; the customer is told and may cancel for free. Answers with the updated order. */
    public ShopOrdersService.ShopOrderDetail reportDeliveryIncident(CurrentPrincipal caller, UUID orderId, String reason, String note, int delayMinutes) {
        UUID vendorId = vendorOf(caller);
        problems.report(vendorId, orderId, reason, note, delayMinutes, caller.id(), Instant.now());
        return orders.get(vendorId, orderId);
    }

    public ShopOrdersService.ShopOrderPage list(CurrentPrincipal caller, Collection<OrderStatus> statuses, LocalDate from, LocalDate to,
            boolean oldestFirst, int page, int size) {
        return orders.list(vendorOf(caller), statuses, from, to, oldestFirst, page, size);
    }

    public ShopOrdersService.ShopOrderDetail get(CurrentPrincipal caller, UUID orderId) {
        return orders.get(vendorOf(caller), orderId);
    }

    public ShopOrdersService.DeliveryRoute route(CurrentPrincipal caller, UUID orderId) {
        return orders.route(vendorOf(caller), orderId);
    }

    public ShopOrdersService.ShopOrderDetail move(CurrentPrincipal caller, UUID orderId, OrderStatus to, String reason) {
        return orders.transition(vendorOf(caller), orderId, to, reason, caller.actorType(), caller.id());
    }

    public void reportCourier(CurrentPrincipal caller, UUID orderId, double lat, double lng, Instant now) {
        courier.report(vendorOf(caller), orderId, lat, lng, now);
    }

    private UUID vendorOf(CurrentPrincipal caller) {
        return shops.operatingVendorOwnedBy(caller.id()).orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_APPROVED",
                "Bạn chưa có cửa hàng được duyệt."));
    }
}
