package com.bonbon.backend.commerce.orderfulfillment.services;

import java.time.LocalDate;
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

    MerchantOrderService(ShopOrderingService shops, ShopOrdersService orders) {
        this.shops = shops;
        this.orders = orders;
    }

    public ShopOrdersService.ShopOrderPage list(CurrentPrincipal caller, Collection<OrderStatus> statuses, LocalDate from, LocalDate to,
            boolean oldestFirst, int page, int size) {
        return orders.list(vendorOf(caller), statuses, from, to, oldestFirst, page, size);
    }

    public ShopOrdersService.ShopOrderDetail get(CurrentPrincipal caller, UUID orderId) {
        return orders.get(vendorOf(caller), orderId);
    }

    public ShopOrdersService.ShopOrderDetail move(CurrentPrincipal caller, UUID orderId, OrderStatus to, String reason) {
        return orders.transition(vendorOf(caller), orderId, to, reason, caller.actorType(), caller.id());
    }

    public ShopOrdersService.ShopOrderDetail markTransferReceived(CurrentPrincipal caller, UUID orderId) {
        return orders.markTransferReceived(vendorOf(caller), orderId);
    }

    private UUID vendorOf(CurrentPrincipal caller) {
        return shops.operatingVendorOwnedBy(caller.id()).orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_APPROVED",
                "Bạn chưa có cửa hàng được duyệt."));
    }
}
