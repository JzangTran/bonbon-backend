package com.bonbon.backend.activity.services;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.identity.legal.services.PersonalDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What the person did in the app while signed in (the latest 1000 events), for the personal-data export. */
@Component
class ActivityPersonalData implements PersonalDataSource {

    private final JdbcClient jdbc;

    ActivityPersonalData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String section() {
        return "activity";
    }

    @Override
    public Object dataOf(UUID userId) {
        List<Map<String, Object>> events = jdbc.sql("""
                select occurred_at, type, surface, shop_id, dish_id, category_id, query from activity.events
                where customer_id = :u order by occurred_at desc limit 1000""")
                .param("u", userId).query((rs, n) -> {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("at", rs.getTimestamp("occurred_at").toInstant().toString());
                    e.put("type", rs.getString("type"));
                    e.put("surface", rs.getString("surface"));
                    e.put("shop", rs.getString("shop_id"));
                    e.put("dish", rs.getString("dish_id"));
                    e.put("category", rs.getString("category_id"));
                    e.put("search", rs.getString("query"));
                    e.values().removeIf(java.util.Objects::isNull);
                    return e;
                }).list();
        return events.isEmpty() ? null : events;
    }
}
