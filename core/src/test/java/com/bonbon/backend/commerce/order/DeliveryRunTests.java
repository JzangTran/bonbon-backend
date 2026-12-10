package com.bonbon.backend.commerce.order;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.identity.authentication.services.TokenService;
import com.bonbon.backend.shared.geo.Geocoder;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Delivery runs: several orders of one shop taken out together, stop by stop. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class DeliveryRunTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;
    @Autowired
    UserRepository users;
    @Autowired
    TokenService tokens;
    @Autowired
    Geocoder geocoder;
    @Autowired
    JdbcClient jdbc;
    String seller;
    UUID sellerId;
    UUID vendorId;
    String dishId;
    String customer;
    UUID customerId;
    String addressId;
    int keySeq;

    @BeforeEach
    void setUp() throws Exception {
        String leaf = jdbc.sql("select id from categories where level = 3 and active order by name limit 1").query(UUID.class).single().toString();
        double lat = -80 + (System.nanoTime() % 1000) * 0.01;
        double lng = 151.2;

        sellerId = newUser("seller", Role.SELLER);
        seller = tokenOf(sellerId, Role.SELLER);
        String place = geocoder.autocomplete("Toà S2", null, null).get(0).placeId();
        call(seller, put("/api/merchant/shop/steps/1"), com.bonbon.backend.ShopAddress.step1("Quán Vòng Đời", "0912345678", "q@example.com"));
        call(seller, put("/api/merchant/shop/steps/2"), Map.of("openingHours", allWeek(), "deliveryRadiusKm", 2, "deliveryFee", 10000));
        jdbc.sql("update vendors set status = 'APPROVED', decided_at = now(), lat = :la, lng = :ln where owner_user_id = :o")
                .param("la", lat).param("ln", lng).param("o", sellerId).update();
        vendorId = jdbc.sql("select id from vendors where owner_user_id = :o").param("o", sellerId).query(UUID.class).single();
        String section = JsonPath.read(call(seller, post("/api/merchant/menu-sections"), Map.of("name", "Món")).andReturn().getResponse().getContentAsString(), "$.sections[0].id");
        dishId = JsonPath.read(call(seller, post("/api/merchant/menu-items"), Map.of("sectionId", section, "categoryId", leaf, "name", "Cơm sườn",
                "price", 40000, "stockQuantity", 10)).andReturn().getResponse().getContentAsString(), "$.sections[0].items[0].id");

        customerId = newUser("customer", Role.CUSTOMER);
        customer = tokenOf(customerId, Role.CUSTOMER);
        addressId = JsonPath.read(call(customer, post("/api/account/addresses"), Map.of("label", "Nhà", "placeId", place, "recipientName", "Khách Thử",
                "recipientPhone", "0987654321", "makeDefault", true)).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.sql("update addresses set lat = :la, lng = :ln where id = :i::uuid").param("la", lat + 0.003).param("ln", lng).param("i", addressId).update();
    }

    @Test
    void twoOrdersGoOutTogetherAndEachStopKeepsItsOwnTime() throws Exception {
        String a = preparing();
        String b = preparing();
        call(seller, post("/api/merchant/delivery-runs"), Map.of("orderIds", List.of(a))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RUN_TOO_SMALL"));
        call(customer, get("/api/merchant/delivery-runs/suggestions"), null).andExpect(status().isForbidden());
        call(seller, get("/api/merchant/delivery-runs/suggestions"), null).andExpect(status().isOk()).andExpect(jsonPath("$[0].orderIds.length()").value(2));

        String run = JsonPath.read(call(seller, post("/api/merchant/delivery-runs"), Map.of("orderIds", List.of(a, b))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PLANNED")).andExpect(jsonPath("$.stops.length()").value(2)).andExpect(jsonPath("$.stops[0].risk").value("OK"))
                .andExpect(jsonPath("$.stops[1].risk").value("OK")).andExpect(jsonPath("$.advice").doesNotExist()).andReturn().getResponse().getContentAsString(), "$.id");
        call(seller, post("/api/merchant/delivery-runs"), Map.of("orderIds", List.of(a, b))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_IN_RUN"));

        call(seller, post("/api/merchant/delivery-runs/" + run + "/start"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OUT"))
                .andExpect(jsonPath("$.stops[0].expectedMinutes").exists());
        call(seller, put("/api/merchant/delivery-runs/" + run + "/stops"), Map.of("orderIds", List.of(b, a))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RUN_NOT_PLANNED"));
        assertThat(statusOf(a)).isEqualTo("OUT_FOR_DELIVERY");
        // the customer sees which stop is theirs and when it is expected
        call(customer, get("/api/orders/" + b), null).andExpect(jsonPath("$.deliveryWatch.runStop").value(2)).andExpect(jsonPath("$.deliveryWatch.runSize").value(2));
        call(seller, put("/api/merchant/delivery-runs/" + run + "/courier"), Map.of("lat", -80.0, "lng", 151.2)).andExpect(status().isNoContent());

        String first = JsonPath.read(call(seller, get("/api/merchant/delivery-runs/" + run), null).andReturn().getResponse().getContentAsString(), "$.stops[0].orderId");
        call(seller, post("/api/merchant/delivery-runs/" + run + "/stops/" + first + "/delivered"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OUT"));
        String second = JsonPath.read(call(seller, get("/api/merchant/delivery-runs/" + run), null).andReturn().getResponse().getContentAsString(), "$.stops[1].orderId");
        call(seller, post("/api/merchant/delivery-runs/" + run + "/stops/" + second + "/delivered"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"));
        call(seller, post("/api/merchant/delivery-runs/" + run + "/stops/" + UUID.randomUUID() + "/delivered"), null).andExpect(status().isNotFound());
        // the shop's statistics count the run and its two orders apart from lone ones
        call(seller, get("/api/merchant/stats/delivery-runs"), null).andExpect(status().isOk()).andExpect(jsonPath("$.runs").value(1))
                .andExpect(jsonPath("$.batchedOrders").value(2)).andExpect(jsonPath("$.ordersPerRun").value(2.0)).andExpect(jsonPath("$.singleOrders").value(0))
                .andExpect(jsonPath("$.batchedLateShare").value(0.0));
    }

    @Test
    void aFarStopNeedsAnAcknowledgementAndIsCappedAtThirtyMinutes() throws Exception {
        String near = preparing();
        String far = preparing();
        jdbc.sql("update ordering.orders set delivery_lat = delivery_lat + 0.5 where id = :o::uuid").param("o", far).update(); // about 55 km away
        call(seller, post("/api/merchant/delivery-runs"), Map.of("orderIds", List.of(near, far))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RUN_RISK_UNCONFIRMED"));
        call(seller, get("/api/merchant/delivery-runs/suggestions"), null).andExpect(jsonPath("$.length()").value(0));
        String run = JsonPath.read(call(seller, post("/api/merchant/delivery-runs"), Map.of("orderIds", List.of(near, far), "acknowledgeRisk", true)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.stops[1].risk").value("LATE")).andExpect(jsonPath("$.stops[1].expectedMinutes").value(30)).andExpect(jsonPath("$.warnings.length()").value(1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        // dropping the far one back out, then the run can be cancelled and the orders are free again
        call(seller, post("/api/merchant/delivery-runs/" + run + "/cancel"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        call(seller, post("/api/merchant/delivery-runs"), Map.of("orderIds", List.of(near, far), "acknowledgeRisk", true)).andExpect(status().isCreated());
    }

    private String statusOf(String order) {
        return jdbc.sql("select status from ordering.orders where id = :o::uuid").param("o", order).query(String.class).single();
    }

    private String preparing() throws Exception {
        keySeq++;
        Map<String, Object> body = Map.of("vendorId", vendorId.toString(), "addressId", addressId, "paymentMethod", "COD",
                "items", List.of(Map.of("menuItemId", dishId, "quantity", 1)));
        String id = JsonPath.read(call(customer, post("/api/orders"), body, "key-run-" + System.nanoTime() + keySeq).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null).andExpect(status().isOk());
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING")).andExpect(status().isOk());
        return id;
    }

    private UUID newUser(String kind, Role role) {
        User u = new User(kind + "-" + System.nanoTime() + "@example.com", null, kind);
        u.addRole(role);
        u.markEmailVerified();
        return users.saveAndFlush(u).getId();
    }

    private String tokenOf(UUID userId, Role role) {
        return tokens.issue(users.findById(userId).orElseThrow(), role, Instant.now()).accessToken();
    }

    private static List<Map<String, Object>> allWeek() {
        List<Map<String, Object>> windows = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            windows.add(Map.of("weekday", day, "opensAt", "00:00", "closesAt", "12:00"));
            windows.add(Map.of("weekday", day, "opensAt", "12:00", "closesAt", "00:00"));
        }
        return windows;
    }

    private ResultActions call(String token, MockHttpServletRequestBuilder request, Object body) throws Exception {
        return call(token, request, body, null);
    }

    private ResultActions call(String token, MockHttpServletRequestBuilder request, Object body, String idempotencyKey) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        return mvc.perform(request);
    }
}
