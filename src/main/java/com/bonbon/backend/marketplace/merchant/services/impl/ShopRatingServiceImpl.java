package com.bonbon.backend.marketplace.merchant.services.impl;

import com.bonbon.backend.marketplace.merchant.*;
import com.bonbon.backend.marketplace.merchant.services.*;

import java.util.UUID;
import java.util.function.Supplier;

import com.bonbon.backend.marketplace.merchant.services.ShopRatingService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ShopRatingServiceImpl implements ShopRatingService {

    private final JdbcClient jdbc;

    ShopRatingServiceImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void refresh(UUID vendorId, Supplier<RatingTotals> totals) {
        // The lock comes first: the totals are read by a later statement, which sees what the previous holder committed.
        jdbc.sql("select id from vendors where id = :id for update").param("id", vendorId).query(UUID.class).optional();
        RatingTotals t = totals.get();
        jdbc.sql("update vendors set rating_sum = :sum, rating_count = :count where id = :id")
                .param("sum", t.sum()).param("count", t.count()).param("id", vendorId).update();
    }
}
