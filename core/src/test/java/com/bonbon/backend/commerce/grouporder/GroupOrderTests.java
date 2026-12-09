package com.bonbon.backend.commerce.grouporder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.commerce.grouporder.services.GroupCartService;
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

/** Group orders: one shared cart, one order placed by the host, and who owes what. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class GroupOrderTests {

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
    @Autowired
    GroupCartService groupCarts;

    String seller;
    UUID sellerId;
    UUID vendorId;
    String dishId;
    String customer;
    UUID customerId;
    String addressId;
    String friend;
    UUID friendId;
    String stranger;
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
        friendId = newUser("friend", Role.CUSTOMER);
        friend = tokenOf(friendId, Role.CUSTOMER);
        stranger = tokenOf(newUser("stranger", Role.CUSTOMER), Role.CUSTOMER);
        jdbc.sql("update addresses set lat = :la, lng = :ln where id = :i::uuid").param("la", lat + 0.003).param("ln", lng).param("i", addressId).update();
    }

    @Test
    void theHostPlacesOneOrderForEverybodyAndTheSplitAddsUp() throws Exception {
        String cart = newCart();
        String code = JsonPath.read(call(customer, get("/api/group-carts/" + cart), null).andReturn().getResponse().getContentAsString(), "$.code");
        call(friend, get("/api/group-carts/" + cart), null).andExpect(status().isNotFound());
        call(friend, post("/api/group-carts/join"), Map.of("code", code.toLowerCase())).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").doesNotExist()).andExpect(jsonPath("$.members.length()").value(2));
        call(friend, post("/api/group-carts/join"), Map.of("code", code)).andExpect(status().isOk()); // idempotent
        call(stranger, post("/api/group-carts/join"), Map.of("code", "ZZZZZZZZ")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CART_NOT_FOUND"));

        call(customer, post("/api/group-carts/" + cart + "/items"), Map.of("menuItemId", dishId, "quantity", 2)).andExpect(status().isOk());
        String friendLine = JsonPath.read(call(friend, post("/api/group-carts/" + cart + "/items"), Map.of("menuItemId", dishId, "quantity", 1))
                .andExpect(jsonPath("$.itemsTotal").value(120000)).andReturn().getResponse().getContentAsString(), "$.items[1].id");
        String hostLine = JsonPath.read(call(customer, get("/api/group-carts/" + cart), null).andReturn().getResponse().getContentAsString(), "$.items[0].id");
        // members edit only their own lines
        call(friend, delete("/api/group-carts/" + cart + "/items/" + hostLine), null).andExpect(status().isNotFound());
        call(friend, put("/api/group-carts/" + cart + "/deadline"), Map.of()).andExpect(status().isForbidden());

        // a quantity change without options keeps the line
        call(friend, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/group-carts/" + cart + "/items/" + friendLine),
                Map.of("menuItemId", dishId, "quantity", 3)).andExpect(status().isOk()).andExpect(jsonPath("$.itemsTotal").value(200000));
        call(friend, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/group-carts/" + cart + "/items/" + friendLine),
                Map.of("menuItemId", dishId, "quantity", 1)).andExpect(jsonPath("$.itemsTotal").value(120000));
        call(customer, post("/api/group-carts/" + cart + "/lock"), null).andExpect(jsonPath("$.status").value("LOCKED"));
        call(friend, post("/api/group-carts/" + cart + "/items"), Map.of("menuItemId", dishId, "quantity", 1)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CART_NOT_OPEN"));
        call(customer, post("/api/group-carts/" + cart + "/reopen"), null).andExpect(jsonPath("$.status").value("OPEN"));

        String key = "key-group-" + System.nanoTime();
        // only the host places it
        call(friend, post("/api/group-carts/" + cart + "/order"), Map.of("addressId", addressId, "paymentMethod", "COD"), key).andExpect(status().isNotFound());
        String id = JsonPath.read(call(customer, post("/api/group-carts/" + cart + "/order"), Map.of("addressId", addressId, "paymentMethod", "COD"), key)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.group.memberCount").value(2)).andExpect(jsonPath("$.group.host").value(true))
                .andExpect(jsonPath("$.totals.grandTotal").value(130000)).andReturn().getResponse().getContentAsString(), "$.id");
        call(customer, post("/api/group-carts/" + cart + "/order"), Map.of("addressId", addressId, "paymentMethod", "COD"), key)
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        assertThat(stock()).isEqualTo(7);
        assertThat(jdbc.sql("select status from grouporder.carts where id = :i::uuid").param("i", cart).query(String.class).single()).isEqualTo("PLACED");
        call(friend, post("/api/group-carts/join"), Map.of("code", code)).andExpect(status().isOk()); // already a member: reads it again

        // the member reads the order, read-only and without the host's phone; the shop sees who chose what
        call(friend, get("/api/orders/" + id), null).andExpect(status().isOk()).andExpect(jsonPath("$.group.readOnly").value(true))
                .andExpect(jsonPath("$.delivery.phone").value("••••321")).andExpect(jsonPath("$.items[0].orderedBy").exists());
        call(friend, post("/api/orders/" + id + "/cancel"), null).andExpect(status().isNotFound());
        call(stranger, get("/api/orders/" + id), null).andExpect(status().isNotFound());
        call(seller, get("/api/merchant/orders/" + id), null).andExpect(status().isOk()).andExpect(jsonPath("$.items[1].orderedBy").exists());
        call(seller, get("/api/merchant/orders"), null).andExpect(jsonPath("$.items[0].groupSize").value(2));

        // 130.000 = 120.000 of food + 10.000 delivery: 80.000 and 40.000 of food share the fee 2:1, the spare dong goes to the larger share
        call(friend, get("/api/orders/" + id + "/split"), null).andExpect(status().isOk()).andExpect(jsonPath("$.grandTotal").value(130000))
                .andExpect(jsonPath("$.shares.length()").value(2)).andExpect(jsonPath("$.shares[0].host").value(true))
                .andExpect(jsonPath("$.shares[0].deliveryFee").value(6667)).andExpect(jsonPath("$.shares[0].total").value(86667))
                .andExpect(jsonPath("$.shares[1].total").value(43333));
        call(stranger, get("/api/orders/" + id + "/split"), null).andExpect(status().isNotFound());
        assertThat(friendLine).isNotBlank();
    }

    @Test
    void aClosedCartRejectsNewMembersAndAnEmptyOneCannotBePlaced() throws Exception {
        String cart = newCart();
        String code = JsonPath.read(call(customer, get("/api/group-carts/" + cart), null).andReturn().getResponse().getContentAsString(), "$.code");
        call(customer, post("/api/group-carts/" + cart + "/order"), Map.of("addressId", addressId, "paymentMethod", "COD"), "key-empty-" + System.nanoTime())
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_EMPTY"));
        // a failed placing leaves the cart as it was
        call(customer, get("/api/group-carts/" + cart), null).andExpect(jsonPath("$.status").value("OPEN"));
        call(customer, post("/api/group-carts/" + cart + "/cancel"), null).andExpect(jsonPath("$.status").value("CANCELLED"));
        call(friend, post("/api/group-carts/join"), Map.of("code", code)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_CLOSED"));
    }

    @Test
    void leavingRemovingAndTheHostRules() throws Exception {
        String cart = newCart();
        String code = JsonPath.read(call(customer, get("/api/group-carts/" + cart), null).andReturn().getResponse().getContentAsString(), "$.code");
        call(friend, post("/api/group-carts/join"), Map.of("code", code));
        call(friend, post("/api/group-carts/" + cart + "/items"), Map.of("menuItemId", dishId, "quantity", 1));
        call(customer, post("/api/group-carts/" + cart + "/leave"), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOST_CANNOT_LEAVE"));
        call(customer, delete("/api/group-carts/" + cart + "/members/" + friendId), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.members.length()").value(1)).andExpect(jsonPath("$.items.length()").value(0));
        call(friend, get("/api/group-carts/" + cart), null).andExpect(status().isNotFound());
        call(friend, post("/api/group-carts/join"), Map.of("code", code)).andExpect(status().isOk());
        call(friend, post("/api/group-carts/" + cart + "/leave"), null).andExpect(status().isNoContent());

        // a rotated code stops the old link
        String fresh = JsonPath.read(call(customer, post("/api/group-carts/" + cart + "/code/rotate"), null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.code");
        assertThat(fresh).isNotEqualTo(code);
        call(friend, post("/api/group-carts/join"), Map.of("code", code)).andExpect(status().isNotFound());
        // a seller account cannot join; a dish of another shop cannot be added
        call(seller, post("/api/group-carts/join"), Map.of("code", fresh)).andExpect(status().isForbidden());
        call(customer, post("/api/group-carts/" + cart + "/items"), Map.of("menuItemId", UUID.randomUUID().toString(), "quantity", 1))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ITEM_UNAVAILABLE"));
    }

    @Test
    void theDeadlineLocksTheCartAndIdleCartsExpire() throws Exception {
        String cart = newCart();
        call(customer, put("/api/group-carts/" + cart + "/deadline"), Map.of("closesAt", Instant.now().minusSeconds(5).toString())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DEADLINE_IN_PAST"));
        call(customer, put("/api/group-carts/" + cart + "/deadline"), Map.of("closesAt", Instant.now().plusSeconds(3600).toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.closesAt").exists());
        jdbc.sql("update grouporder.carts set closes_at = now() - interval '1 minute' where id = :i::uuid").param("i", cart).update();
        assertThat(groupCarts.runTimers(Instant.now())).isGreaterThanOrEqualTo(1);
        call(customer, get("/api/group-carts/" + cart), null).andExpect(jsonPath("$.status").value("LOCKED"));
        call(customer, post("/api/group-carts/" + cart + "/reopen"), null).andExpect(jsonPath("$.status").value("OPEN")).andExpect(jsonPath("$.closesAt").doesNotExist());

        jdbc.sql("update grouporder.carts set last_activity_at = now() - interval '25 hours' where id = :i::uuid").param("i", cart).update();
        groupCarts.runTimers(Instant.now());
        call(customer, get("/api/group-carts/" + cart), null).andExpect(jsonPath("$.status").value("EXPIRED"));
        assertThat(jdbc.sql("select count(*) from communication.notifications where recipient_id = :u and type = 'GROUP_CART'").param("u", customerId).query(Integer.class).single())
                .isEqualTo(2); // the automatic lock and the expiry tell everybody, the host included
    }

    @Test
    void aHostMayKeepOnlyThreeOpenCarts() throws Exception {
        newCart();
        newCart();
        newCart();
        call(customer, post("/api/group-carts"), Map.of("vendorId", vendorId.toString())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOO_MANY_OPEN_CARTS"));
    }

    private String newCart() throws Exception {
        return JsonPath.read(call(customer, post("/api/group-carts"), Map.of("vendorId", vendorId.toString())).andExpect(status().isCreated())
                .andExpect(jsonPath("$.joinUrl").exists()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private int stock() {
        return jdbc.sql("select stock_quantity from menu_items where id = :i::uuid").param("i", dishId).query(Integer.class).single();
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
