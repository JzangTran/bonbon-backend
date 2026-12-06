package com.bonbon.backend.commerce.order.services;

import java.util.EnumSet;
import java.util.UUID;

import com.bonbon.backend.marketplace.merchantapproval.models.ClosureTally;
import com.bonbon.backend.marketplace.merchantapproval.services.ClosureWork;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.services.ShopOrdersService;
import org.springframework.stereotype.Component;

/** A closing shop must finish the orders it is still making or delivering. */
@Component
class OrderClosureWork implements ClosureWork {

    private final ShopOrdersService orders;

    OrderClosureWork(ShopOrdersService orders) {
        this.orders = orders;
    }

    @Override
    public void count(UUID vendorId, ClosureTally tally) {
        tally.inProgressOrders(orders.list(vendorId, EnumSet.of(OrderStatus.PLACED, OrderStatus.CONFIRMED, OrderStatus.PREPARING, OrderStatus.OUT_FOR_DELIVERY),
                null, null, false, 0, 1).total());
    }
}
