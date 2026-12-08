package com.bonbon.backend.activity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.activity.services.ActivityService;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.identity.authentication.services.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What the app reports: who it is tied to, what is kept and what is dropped, clearing it, forgetting old events. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class ActivityTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    UserRepository users;

    @Autowired
    TokenService tokens;

    @Autowired
    ActivityService activity;

    @Test
    void aGuestsEventsAreKeptByDeviceWithTheirFieldsAndRoundedPosition() throws Exception {
        UUID device = UUID.randomUUID();
        UUID shop = UUID.randomUUID();
        UUID dish = UUID.randomUUID();
        String now = Instant.now().toString();
        send(null, device, """
                [{"type":"SEARCH","at":"%s","surface":"SEARCH","query":"  bún   bò ","resultCount":7,"shopId":"%s"},
                 {"type":"IMPRESSION","at":"%s","surface":"HOME","items":[{"shopId":"%s","dishId":"%s","position":0}],"lat":10.800333,"lng":106.708992},
                 {"type":"DISH_VIEW","at":"%s","surface":"HOME","shopId":"%s","dishId":"%s","position":0},
                 {"type":"CART_ADD","at":"%s","shopId":"%s","dishId":"%s"}]"""
                .formatted(now, shop, now, shop, dish, now, shop, dish, now, shop, dish))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accepted").value(3)).andExpect(jsonPath("$.dropped").value(1));

        List<Map<String, Object>> rows = jdbc.sql("select * from activity.events where device_id = :d order by id").param("d", device).query().listOfRows();
        assertThat(rows).extracting(r -> r.get("type")).containsExactly("SEARCH", "IMPRESSION", "DISH_VIEW");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("customer_id")).isNull();
            assertThat(r.get("platform")).isEqualTo("ANDROID");
            assertThat(r.get("app_version")).isEqualTo("1.4.0");
        });
        assertThat(rows.get(0).get("query")).isEqualTo("bún bò");
        assertThat(rows.get(0).get("shop_id")).as("fields of other types are not kept").isNull();
        assertThat(rows.get(1).get("lat")).isEqualTo(10.8);
        assertThat(rows.get(1).get("lng")).isEqualTo(106.709);
        assertThat(rows.get(1).get("items").toString()).contains(dish.toString());
        assertThat(rows.get(2).get("dish_id")).isEqualTo(dish);
    }

    @Test
    void aCustomersEventsAreTiedToTheAccountAndTheyCanClearThem() throws Exception {
        User customer = customer();
        String token = tokens.issue(customer, Role.CUSTOMER, Instant.now()).accessToken();
        UUID device = UUID.randomUUID();
        send(token, device, """
                [{"type":"APP_OPEN","at":"%s"},{"type":"SHOP_VIEW","at":"%s","shopId":"%s","surface":"HOME","position":3}]"""
                .formatted(Instant.now(), Instant.now(), UUID.randomUUID()))
                .andExpect(jsonPath("$.accepted").value(2));
        assertThat(jdbc.sql("select count(*) from activity.events where customer_id = :c").param("c", customer.getId()).query(Long.class).single()).isEqualTo(2);

        mvc.perform(delete("/api/activity/events").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(2));
        assertThat(jdbc.sql("select count(*) from activity.events where device_id = :d").param("d", device).query(Long.class).single()).isZero();
    }

    @Test
    void oldEventsAreDroppedAndFutureOnesTakeTheServerTime() throws Exception {
        UUID device = UUID.randomUUID();
        Instant before = Instant.now();
        send(null, device, """
                [{"type":"APP_OPEN","at":"%s"},{"type":"APP_OPEN","at":"%s"}]"""
                .formatted(before.minus(Duration.ofDays(4)), before.plus(Duration.ofDays(1))))
                .andExpect(jsonPath("$.accepted").value(1)).andExpect(jsonPath("$.dropped").value(1));
        Instant at = jdbc.sql("select occurred_at from activity.events where device_id = :d").param("d", device).query(java.sql.Timestamp.class).single().toInstant();
        assertThat(at).isBetween(before.minusSeconds(1), Instant.now().plusSeconds(1));
    }

    @Test
    void aBatchNeedsADeviceAndAtMostFiftyEvents() throws Exception {
        mvc.perform(post("/api/activity/events").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"%s\",\"events\":[{\"type\":\"APP_OPEN\",\"at\":\"%s\"}]}".formatted(UUID.randomUUID(), Instant.now())))
                .andExpect(status().isBadRequest());
        String many = String.join(",", java.util.Collections.nCopies(51, "{\"type\":\"APP_OPEN\",\"at\":\"%s\"}".formatted(Instant.now())));
        send(null, UUID.randomUUID(), "[" + many + "]").andExpect(status().isBadRequest());
    }

    @Test
    void eventsOlderThanTheRetentionAreForgotten() {
        UUID device = UUID.randomUUID();
        jdbc.sql("""
                insert into activity.events (occurred_at, received_at, device_id, session_id, type)
                values (now() - interval '200 days', now() - interval '200 days', :d, :d, 'APP_OPEN'), (now(), now(), :d, :d, 'APP_OPEN')""")
                .param("d", device).update();
        activity.purgeOlderThan(Duration.ofDays(180));
        assertThat(jdbc.sql("select count(*) from activity.events where device_id = :d").param("d", device).query(Long.class).single()).isEqualTo(1);
    }

    private org.springframework.test.web.servlet.ResultActions send(String token, UUID device, String events) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/activity/events").contentType(MediaType.APPLICATION_JSON)
                .header("X-App-Platform", "android").header("X-App-Version", "1.4.0")
                .content("{\"deviceId\":\"%s\",\"sessionId\":\"%s\",\"events\":%s}".formatted(device, UUID.randomUUID(), events));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private User customer() {
        User user = new User("activity-" + System.nanoTime() + "@example.com", null, "Khách");
        user.addRole(Role.CUSTOMER);
        user.markEmailVerified();
        return users.saveAndFlush(user);
    }
}
