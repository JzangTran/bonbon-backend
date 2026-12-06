package com.bonbon.backend.commerce.order.services.impl;

import com.bonbon.backend.commerce.order.*;
import com.bonbon.backend.commerce.order.services.*;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.bonbon.backend.commerce.order.services.OrderMoneyService;
import com.bonbon.backend.commerce.order.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class OrderMoneyServiceImpl implements OrderMoneyService {

    private final OrderRepository orders;

    OrderMoneyServiceImpl(OrderRepository orders) {
        this.orders = orders;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Money> of(UUID orderId) {
        return orders.findById(orderId).map(o -> new Money(o.getId(), o.getVendorId(), o.getPaymentMethod(), o.getItemsTotal(), o.getDiscount(),
                o.getDeliveryFee(), o.getGrandTotal(), o.getCommissionAmount()));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Long> numbers(Collection<UUID> orderIds) {
        Map<UUID, Long> result = new HashMap<>();
        if (!orderIds.isEmpty()) {
            orders.findAllById(orderIds).forEach(o -> result.put(o.getId(), o.getNumber()));
        }
        return result;
    }
}
