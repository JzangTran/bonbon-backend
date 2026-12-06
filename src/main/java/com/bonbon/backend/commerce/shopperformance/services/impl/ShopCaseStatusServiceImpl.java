package com.bonbon.backend.commerce.shopperformance.services.impl;

import com.bonbon.backend.commerce.shopperformance.*;
import com.bonbon.backend.commerce.shopperformance.services.*;

import java.util.UUID;

import com.bonbon.backend.commerce.shopperformance.services.ShopCaseStatusService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ShopCaseStatusServiceImpl implements ShopCaseStatusService {

    private final JdbcClient jdbc;

    ShopCaseStatusServiceImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public long openCases(UUID vendorId) {
        return jdbc.sql("select count(*) from order_cases where vendor_id = :v and status in ('AWAITING_SHOP', 'AWAITING_CUSTOMER', 'OPEN')").param("v", vendorId).query(Long.class).single();
    }

    @Override
    @Transactional(readOnly = true)
    public long pendingAppeals(UUID vendorId) {
        return jdbc.sql("select count(*) from shop_penalties where vendor_id = :v and appeal_status = 'PENDING'").param("v", vendorId).query(Long.class).single();
    }
}
