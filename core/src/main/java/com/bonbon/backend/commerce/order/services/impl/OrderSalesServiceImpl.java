package com.bonbon.backend.commerce.order.services.impl;

import com.bonbon.backend.commerce.order.services.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.commerce.order.services.OrderSalesService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class OrderSalesServiceImpl implements OrderSalesService {

    private final JdbcClient jdbc;

    OrderSalesServiceImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Bucket> revenue(UUID vendorId, Instant from, Instant to, String granularity) {
        // date_trunc takes its unit as text; the caller has already limited it to day, week or month.
        return jdbc.sql("""
                select date_trunc(:g, finished_at at time zone 'Asia/Ho_Chi_Minh')::date as start, count(*) as orders, sum(grand_total) as revenue
                from orders where vendor_id = :v and status = 'DELIVERED' and finished_at >= :from and finished_at < :to
                group by 1 order by 1""")
                .param("g", granularity).param("v", vendorId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query((rs, n) -> new Bucket(rs.getDate("start").toLocalDate(), rs.getLong("orders"), rs.getLong("revenue"))).list();
    }

    @Override
    @Transactional(readOnly = true)
    public RunStats deliveryRuns(UUID vendorId, Instant from, Instant to) {
        return jdbc.sql("""
                select count(distinct delivery_run_id) as runs,
                       count(*) filter (where delivery_run_id is not null) as batched,
                       count(*) filter (where delivery_run_id is null) as single,
                       avg(extract(epoch from finished_at - out_for_delivery_at) / 60) filter (where delivery_run_id is not null) as batched_minutes,
                       avg(extract(epoch from finished_at - out_for_delivery_at) / 60) filter (where delivery_run_id is null) as single_minutes,
                       avg(case when delivery_late_at is not null then 1.0 else 0.0 end) filter (where delivery_run_id is not null) as batched_late,
                       avg(case when delivery_late_at is not null then 1.0 else 0.0 end) filter (where delivery_run_id is null) as single_late
                from orders
                where status = 'DELIVERED' and out_for_delivery_at is not null and finished_at >= :from and finished_at < :to
                  and (cast(:v as uuid) is null or vendor_id = cast(:v as uuid))""")
                .param("v", vendorId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query((rs, n) -> new RunStats(rs.getLong("runs"), rs.getLong("batched"), rs.getLong("single"), decimal(rs, "batched_minutes"),
                        decimal(rs, "single_minutes"), decimal(rs, "batched_late"), decimal(rs, "single_late"))).single();
    }

    private static Double decimal(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        java.math.BigDecimal v = rs.getBigDecimal(column);
        return v == null ? null : Math.round(v.doubleValue() * 100) / 100.0;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TopDish> topDishes(UUID vendorId, Instant from, Instant to, int limit) {
        return jdbc.sql("""
                select i.menu_item_id, (array_agg(i.name order by o.finished_at desc))[1] as name, sum(i.quantity) as quantity, sum(i.line_total) as revenue
                from order_items i join orders o on o.id = i.order_id
                where o.vendor_id = :v and o.status = 'DELIVERED' and o.finished_at >= :from and o.finished_at < :to
                group by i.menu_item_id order by sum(i.quantity) desc, sum(i.line_total) desc, i.menu_item_id limit :limit""")
                .param("v", vendorId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to)).param("limit", limit)
                .query((rs, n) -> new TopDish(rs.getObject("menu_item_id", UUID.class), rs.getString("name"), rs.getLong("quantity"), rs.getLong("revenue")))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<DishWeeks> weeklyDishSales(UUID vendorId, Instant now, int weeks) {
        Map<UUID, int[]> found = new LinkedHashMap<>();
        jdbc.sql("""
                select i.menu_item_id, floor(extract(epoch from (cast(:now as timestamptz) - o.finished_at)) / 604800)::int as ago, sum(i.quantity) as n
                from order_items i join orders o on o.id = i.order_id
                where o.vendor_id = :v and o.status = 'DELIVERED'
                  and o.finished_at > cast(:now as timestamptz) - make_interval(days => :days) and o.finished_at <= cast(:now as timestamptz)
                group by 1, 2""")
                .param("v", vendorId).param("now", Timestamp.from(now)).param("days", weeks * 7)
                .query(rs -> {
                    int ago = rs.getInt("ago");
                    if (ago >= 0 && ago < weeks) {
                        found.computeIfAbsent(rs.getObject("menu_item_id", UUID.class), k -> new int[weeks])[weeks - 1 - ago] = rs.getInt("n");
                    }
                });
        return found.entrySet().stream().map(e -> new DishWeeks(e.getKey(), Arrays.stream(e.getValue()).boxed().toList())).toList();
    }
}
