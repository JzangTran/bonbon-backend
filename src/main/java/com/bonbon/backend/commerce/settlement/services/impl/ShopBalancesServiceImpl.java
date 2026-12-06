package com.bonbon.backend.commerce.settlement.services.impl;

import com.bonbon.backend.commerce.settlement.*;
import com.bonbon.backend.commerce.settlement.services.*;

import java.util.UUID;

import com.bonbon.backend.commerce.settlement.services.ShopBalancesService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ShopBalancesServiceImpl implements ShopBalancesService {

    private final JdbcClient jdbc;

    ShopBalancesServiceImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public long balance(UUID vendorId) {
        return jdbc.sql("select coalesce(sum(amount), 0) from ledger_entries where vendor_id = :v").param("v", vendorId).query(Long.class).single();
    }

    @Override
    @Transactional(readOnly = true)
    public long heldForCases(UUID vendorId) {
        return jdbc.sql("select coalesce(sum(amount), 0) from settlement_case_holds where vendor_id = :v and released_at is null").param("v", vendorId).query(Long.class).single();
    }
}
