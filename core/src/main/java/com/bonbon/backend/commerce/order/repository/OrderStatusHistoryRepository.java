package com.bonbon.backend.commerce.order.repository;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.commerce.order.entity.OrderStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderStatusHistoryRepository extends JpaRepository<OrderStatusHistory, UUID> {

    List<OrderStatusHistory> findByOrderIdOrderByCreatedAtAsc(UUID orderId);
}
