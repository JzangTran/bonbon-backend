package com.bonbon.backend.marketplace.merchant.services.impl;

import com.bonbon.backend.marketplace.merchant.*;
import com.bonbon.backend.marketplace.merchant.services.*;

import java.util.UUID;

import com.bonbon.backend.marketplace.merchant.services.ShopPerformanceStandingService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Written with SQL, not the entity: the weekly job changes it while a seller may be editing the same shop. */
@Service
class ShopPerformanceStandingServiceImpl implements ShopPerformanceStandingService {

    private final JdbcClient jdbc;

    ShopPerformanceStandingServiceImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void setRestricted(UUID vendorId, boolean restricted) {
        jdbc.sql("update vendors set performance_restricted = :r where id = :id").param("r", restricted).param("id", vendorId).update();
    }
}
