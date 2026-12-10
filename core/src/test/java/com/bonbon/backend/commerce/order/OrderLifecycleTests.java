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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The order lifecycle from both sides; each test builds its own shop, dish and customer. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class OrderLifecycleTests {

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
    org.springframework.data.redis.core.StringRedisTemplate redis;

    @Autowired
    com.bonbon.backend.commerce.order.services.DeliveryProblemService problems;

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
    void anOrderWalksTheWholeLifecycleAndCodIsPaidAtTheEnd() throws Exception {
        String id = place(2);
        assertThat(stock()).isEqualTo(8);

        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED")).andExpect(jsonPath("$.handoverDeadline").exists())
                .andExpect(jsonPath("$.responseDeadline").doesNotExist());
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING")).andExpect(jsonPath("$.status").value("PREPARING"));
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "OUT_FOR_DELIVERY")).andExpect(jsonPath("$.status").value("OUT_FOR_DELIVERY"))
                .andExpect(jsonPath("$.paymentStatus").value("PENDING"));
        call(customer, post("/api/orders/" + id + "/received"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED")).andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.timeline.length()").value(5))
                .andExpect(jsonPath("$.timeline[1].by").value("SHOP")).andExpect(jsonPath("$.timeline[4].by").value("CUSTOMER"));

        assertThat(stock()).isEqualTo(8); // delivered orders keep their stock consumed
        assertThat(jdbc.sql("select finished_at is not null and confirmed_at is not null and out_for_delivery_at is not null from orders where id = :i::uuid")
                .param("i", id).query(Boolean.class).single()).isTrue();
        call(seller, get("/api/merchant/orders/" + id), null).andExpect(jsonPath("$.status").value("DELIVERED"))
                .andExpect(jsonPath("$.customerPhone").value("0987654321")).andExpect(jsonPath("$.contactMasked").value(false));
        // Nothing moves a finished order again.
        call(customer, post("/api/orders/" + id + "/cancel"), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
    }

    @Test
    void theShopMayMarkDeliveredAndTheSecondPressLoses() throws Exception {
        String id = place(1);
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null);
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING"));
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "OUT_FOR_DELIVERY"));
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "DELIVERED")).andExpect(status().isOk());
        call(customer, post("/api/orders/" + id + "/received"), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_ALREADY_CHANGED"));
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
    }

    @Test
    void stepsCannotBeSkippedAndTheSamePressTwiceIsHarmless() throws Exception {
        String id = place(1);
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "OUT_FOR_DELIVERY")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING")).andExpect(status().isConflict());
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null).andExpect(status().isOk());
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_ALREADY_CHANGED"));
        call(customer, post("/api/orders/" + id + "/received"), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
    }

    @Test
    void rejectingNeedsAReasonAndGivesTheStockBack() throws Exception {
        String id = place(3);
        assertThat(stock()).isEqualTo(7);
        call(seller, post("/api/merchant/orders/" + id + "/reject"), Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        call(seller, post("/api/merchant/orders/" + id + "/reject"), Map.of("reason", "Hết nguyên liệu")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.timeline[1].reason").value("Hết nguyên liệu"));
        assertThat(stock()).isEqualTo(10);
        call(customer, get("/api/orders/" + id), null).andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.timeline[1].reason").value("Hết nguyên liệu"));
        assertThat(jdbc.sql("select payment_status from orders where id = :i::uuid").param("i", id).query(String.class).single()).isEqualTo("PENDING");
    }

    @Test
    void theCustomerCancelsFreelyUntilPreparingStarts() throws Exception {
        String early = place(1);
        call(customer, post("/api/orders/" + early + "/cancel"), Map.of("reason", "Đổi ý")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.timeline[1].by").value("CUSTOMER"));
        assertThat(stock()).isEqualTo(10);

        String confirmed = place(1);
        call(seller, post("/api/merchant/orders/" + confirmed + "/confirm"), null);
        call(customer, post("/api/orders/" + confirmed + "/cancel"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        String preparing = place(1);
        call(seller, post("/api/merchant/orders/" + preparing + "/confirm"), null);
        call(seller, post("/api/merchant/orders/" + preparing + "/status"), Map.of("to", "PREPARING"));
        call(customer, post("/api/orders/" + preparing + "/cancel"), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
        assertThat(stock()).isEqualTo(9);
    }

    @Test
    void theShopCanCancelAfterConfirmingButNeedsAReason() throws Exception {
        String id = place(2);
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null);
        call(seller, post("/api/merchant/orders/" + id + "/cancel"), Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        call(seller, post("/api/merchant/orders/" + id + "/cancel"), Map.of("reason", "Hỏng bếp")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(stock()).isEqualTo(10);
        // on the way the shop may still give up (theShopMayGiveUpOnTheWayWithAReason), never without a reason
        String out = onTheWay();
        call(seller, post("/api/merchant/orders/" + out + "/cancel"), Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
    }

    @Test
    void theShopListsAndReadsOnlyItsOwnOrders() throws Exception {
        String first = place(1);
        place(1);
        call(seller, post("/api/merchant/orders/" + first + "/confirm"), null);

        call(seller, get("/api/merchant/orders?status=PLACED&sort=oldest"), null).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].responseDeadline").exists()).andExpect(jsonPath("$.items[0].customerName").value("Khách Thử"))
                .andExpect(jsonPath("$.items[0].itemsPreview").value("1× Cơm sườn"));
        call(seller, get("/api/merchant/orders"), null).andExpect(jsonPath("$.total").value(2));
        call(seller, get("/api/merchant/orders?status=CONFIRMED&status=PLACED&size=1"), null).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.total").value(2));
        call(seller, get("/api/merchant/orders?from=2999-01-01"), null).andExpect(jsonPath("$.total").value(0));
        call(seller, get("/api/merchant/orders?size=500"), null).andExpect(status().isBadRequest());

        UUID otherSeller = newUser("seller2", Role.SELLER);
        String otherToken = tokenOf(otherSeller, Role.SELLER);
        mvc.perform(get("/api/merchant/orders/" + first).header("Authorization", "Bearer " + otherToken)).andExpect(status().isConflict());
        mvc.perform(post("/api/merchant/orders/" + first + "/confirm").header("Authorization", "Bearer " + otherToken)).andExpect(status().isConflict());
        call(customer, get("/api/merchant/orders"), null).andExpect(status().isForbidden());
    }

    @Test
    void oneOrdersResourceServesBothSidesByTheirRole() throws Exception {
        String id = place(1);
        // The shop reads the same path and gets its own view.
        call(seller, get("/api/orders"), null).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].customerName").value("Khách Thử")).andExpect(jsonPath("$.items[0].responseDeadline").exists());
        call(seller, get("/api/orders/" + id), null).andExpect(status().isOk()).andExpect(jsonPath("$.delivery.phone").value("0987654321"))
                .andExpect(jsonPath("$.contactMasked").value(false));
        call(customer, get("/api/orders"), null).andExpect(jsonPath("$.items[0].shopName").exists()).andExpect(jsonPath("$.items[0].customerName").doesNotExist());
        // Each side may only do its own actions.
        call(customer, post("/api/orders/" + id + "/confirm"), null).andExpect(status().isForbidden());
        call(customer, post("/api/orders/" + id + "/reject"), Map.of("reason", "x")).andExpect(status().isForbidden());
        call(seller, post("/api/orders/" + id + "/received"), null).andExpect(status().isForbidden());
        call(seller, post("/api/orders/" + id + "/confirm"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        call(seller, post("/api/orders/" + id + "/status"), Map.of("to", "PREPARING")).andExpect(jsonPath("$.status").value("PREPARING"));
        call(seller, post("/api/orders/" + id + "/cancel"), Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        call(seller, post("/api/orders/" + id + "/cancel"), Map.of("reason", "Hỏng bếp")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void theShopSeesTheWayToTheCustomerOnlyWhileItHasToDeliver() throws Exception {
        String id = place(1);
        call(seller, get("/api/orders/" + id + "/route"), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROUTE_NOT_AVAILABLE")).andExpect(jsonPath("$.status").value("PLACED"));
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null);
        call(seller, get("/api/orders/" + id + "/route"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.shop.lat").isNumber()).andExpect(jsonPath("$.customer.lat").isNumber())
                .andExpect(jsonPath("$.distanceKm").isNumber()).andExpect(jsonPath("$.durationMinutes").isNumber())
                .andExpect(jsonPath("$.path.length()").value(2));
        call(customer, get("/api/orders/" + id + "/route"), null).andExpect(status().isForbidden());
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING"));
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "OUT_FOR_DELIVERY"));
        call(seller, get("/api/orders/" + id + "/route"), null).andExpect(status().isOk());
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "DELIVERED"));
        call(seller, get("/api/orders/" + id + "/route"), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROUTE_NOT_AVAILABLE"));
    }

    @Test
    void theCustomerFollowsTheOrderOnAMapAndTheCourierOnlyWhileItIsOnItsWay() throws Exception {
        String id = place(1);
        // from the moment it is placed: the shop, the drop-off and the road, without a courier
        call(customer, get("/api/orders/" + id + "/courier"), null).andExpect(status().isOk()).andExpect(jsonPath("$.courier").doesNotExist())
                .andExpect(jsonPath("$.shop.lat").isNumber()).andExpect(jsonPath("$.destination.lat").isNumber());
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null);
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING"));
        call(seller, put("/api/orders/" + id + "/courier"), Map.of("lat", 21.0, "lng", 105.8)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COURIER_NOT_AVAILABLE")).andExpect(jsonPath("$.status").value("PREPARING"));
        call(customer, get("/api/orders/" + id + "/courier"), null).andExpect(status().isOk()).andExpect(jsonPath("$.courier").doesNotExist());

        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "OUT_FOR_DELIVERY"));
        // before the first report: the way from the shop
        call(customer, get("/api/orders/" + id + "/courier"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.courier").doesNotExist()).andExpect(jsonPath("$.shop.lat").isNumber())
                .andExpect(jsonPath("$.destination.lat").isNumber()).andExpect(jsonPath("$.durationMinutes").isNumber())
                .andExpect(jsonPath("$.path.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));

        var shopNode = JSON.readTree(call(customer, get("/api/orders/" + id + "/courier"), null).andReturn().getResponse().getContentAsString()).path("shop");
        double[] shop = {shopNode.path("lat").asDouble(), shopNode.path("lng").asDouble()};
        call(seller, put("/api/orders/" + id + "/courier"), Map.of("lat", shop[0], "lng", shop[1])).andExpect(status().isNoContent());
        call(customer, get("/api/orders/" + id + "/courier"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.courier.lat").value(shop[0])).andExpect(jsonPath("$.courier.at").isString());

        call(customer, put("/api/orders/" + id + "/courier"), Map.of("lat", 21.0, "lng", 105.8)).andExpect(status().isForbidden());
        call(seller, put("/api/orders/" + id + "/courier"), Map.of("lat", 91, "lng", 105.8)).andExpect(status().isBadRequest());

        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "DELIVERED"));
        call(customer, get("/api/orders/" + id + "/courier"), null).andExpect(status().isConflict());
        org.assertj.core.api.Assertions.assertThat(redis.hasKey("courier:position:" + id)).isFalse();
    }

    @Test
    void aProblemOnTheWayLetsTheCustomerCancelForFreeAndCountsAgainstTheShop() throws Exception {
        String id = onTheWay();
        call(customer, post("/api/orders/" + id + "/cancel"), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
        call(customer, get("/api/orders/" + id), null).andExpect(jsonPath("$.deliveryWatch.late").value(false))
                .andExpect(jsonPath("$.deliveryWatch.customerMayCancel").value(false)).andExpect(jsonPath("$.deliveryWatch.expectedBy").isString());

        call(seller, post("/api/orders/" + id + "/delivery-incidents"), Map.of("reason", "SPACESHIP", "delayMinutes", 15)).andExpect(status().isBadRequest());
        call(customer, post("/api/orders/" + id + "/delivery-incidents"), Map.of("reason", "VEHICLE", "delayMinutes", 15)).andExpect(status().isForbidden());
        call(seller, post("/api/orders/" + id + "/delivery-incidents"), Map.of("reason", "VEHICLE", "note", "Thủng lốp", "delayMinutes", 15))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deliveryWatch.incident.reason").value("VEHICLE"));
        org.assertj.core.api.Assertions.assertThat(notifications(id, "DELIVERY_INCIDENT")).isEqualTo(1);
        call(customer, get("/api/orders/" + id), null).andExpect(jsonPath("$.deliveryWatch.customerMayCancel").value(true))
                .andExpect(jsonPath("$.deliveryWatch.incident.delayMinutes").value(15));

        call(customer, post("/api/orders/" + id + "/cancel"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        // the shop hears it was cancelled on the way and counts against it, not "stop preparing"
        org.assertj.core.api.Assertions.assertThat(jdbc.sql("select body from communication.notifications where order_id = :o::uuid and type = 'ORDER_CANCELLED'")
                .param("o", id).query(String.class).single()).contains("tỷ lệ đơn lỗi");
        org.assertj.core.api.Assertions.assertThat(jdbc.sql("select count(*) from ordering.shop_fault_events where order_id = :o::uuid and type = 'DELIVERY_FAILED'")
                .param("o", id).query(Integer.class).single()).isEqualTo(1);
        call(seller, post("/api/orders/" + id + "/delivery-incidents"), Map.of("reason", "VEHICLE", "delayMinutes", 15)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_OUT_FOR_DELIVERY"));
    }

    @Test
    void theSystemNoticesALateOrderAndASilentCourierOnce() throws Exception {
        String id = onTheWay();
        java.time.Instant now = java.time.Instant.now();
        problems.watch(now);
        org.assertj.core.api.Assertions.assertThat(notifications(id, "DELIVERY_LATE")).isZero();

        jdbc.sql("update ordering.orders set out_for_delivery_at = now() - interval '40 minutes' where id = :o::uuid").param("o", id).update();
        redis.opsForValue().set("courier:seen:" + id, Long.toString(now.minusSeconds(600).toEpochMilli()));
        problems.watch(now);
        problems.watch(now.plusSeconds(60));
        // one to the customer and one to the shop, and only once
        org.assertj.core.api.Assertions.assertThat(notifications(id, "DELIVERY_LATE")).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(notifications(id, "COURIER_SIGNAL_LOST")).isEqualTo(1);
        call(customer, get("/api/orders/" + id), null).andExpect(jsonPath("$.deliveryWatch.late").value(true))
                .andExpect(jsonPath("$.deliveryWatch.customerMayCancel").value(true));
    }

    @Test
    void aDeliveryLongPastItsTimeGoesToTheAdministratorsWhoMayCancelIt() throws Exception {
        String id = onTheWay();
        String admin = tokenOf(newUser("admin", Role.ADMIN), Role.ADMIN);
        java.time.Instant now = java.time.Instant.now();
        // late (40 minutes out, 30 expected) but not yet stuck (30 more past that)
        jdbc.sql("update ordering.orders set out_for_delivery_at = now() - interval '40 minutes' where id = :o::uuid").param("o", id).update();
        problems.watch(now);
        // other tests leave their own old deliveries in the list: look at this order only
        call(admin, get("/api/stuck-deliveries"), null).andExpect(status().isOk()).andExpect(jsonPath("$[?(@.orderId == '" + id + "')]").isEmpty());

        jdbc.sql("update ordering.orders set out_for_delivery_at = now() - interval '70 minutes' where id = :o::uuid").param("o", id).update();
        problems.watch(now);
        problems.watch(now.plusSeconds(60));
        org.assertj.core.api.Assertions.assertThat(notifications(id, "DELIVERY_STUCK")).isEqualTo(2);
        call(admin, get("/api/stuck-deliveries"), null).andExpect(status().isOk()).andExpect(jsonPath("$[?(@.orderId == '" + id + "')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.orderId == '" + id + "')].vendorName").value("Quán Vòng Đời"))
                .andExpect(jsonPath("$[?(@.orderId == '" + id + "')].minutesLate").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.greaterThanOrEqualTo(39))));
        call(customer, get("/api/stuck-deliveries"), null).andExpect(status().isForbidden());

        // a new estimate from the shop takes it out of the queue
        call(seller, post("/api/orders/" + id + "/delivery-incidents"), Map.of("reason", "TRAFFIC", "delayMinutes", 15)).andExpect(status().isOk());
        call(admin, get("/api/stuck-deliveries"), null).andExpect(jsonPath("$[?(@.orderId == '" + id + "')]").isEmpty());

        call(admin, post("/api/stuck-deliveries/" + id + "/cancel"), Map.of()).andExpect(status().isBadRequest());
        call(admin, post("/api/stuck-deliveries/" + id + "/cancel"), Map.of("reason", "Quán không liên lạc được")).andExpect(status().isNoContent());
        call(customer, get("/api/orders/" + id), null).andExpect(jsonPath("$.status").value("CANCELLED"));
        org.assertj.core.api.Assertions.assertThat(jdbc.sql("select count(*) from ordering.shop_fault_events where order_id = :o::uuid and type = 'DELIVERY_FAILED'")
                .param("o", id).query(Integer.class).single()).isEqualTo(1);
        call(admin, post("/api/stuck-deliveries/" + id + "/cancel"), Map.of("reason", "lần nữa")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_OUT_FOR_DELIVERY"));
    }

    @Test
    void theShopMayGiveUpOnTheWayWithAReason() throws Exception {
        String id = onTheWay();
        call(seller, post("/api/orders/" + id + "/cancel"), Map.of("reason", "Người giao gặp tai nạn")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    private String onTheWay() throws Exception {
        String id = place(1);
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null);
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING"));
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "OUT_FOR_DELIVERY"));
        return id;
    }

    private int notifications(String orderId, String type) {
        return jdbc.sql("select count(*) from communication.notifications where order_id = :o::uuid and type = :t")
                .param("o", orderId).param("t", type).query(Integer.class).single();
    }

    @Test
    void anotherShopsApprovedSellerGetsNotFound() throws Exception {
        String id = place(1);
        UUID otherSeller = newUser("seller3", Role.SELLER);
        String otherToken = tokenOf(otherSeller, Role.SELLER);
        String place = geocoder.autocomplete("Toà S2", null, null).get(0).placeId();
        call(otherToken, put("/api/merchant/shop/steps/1"), com.bonbon.backend.ShopAddress.step1("Quán Khác", "0912345678", "k@example.com"));
        jdbc.sql("update vendors set status = 'APPROVED', decided_at = now() where owner_user_id = :o").param("o", otherSeller).update();
        mvc.perform(get("/api/merchant/orders/" + id).header("Authorization", "Bearer " + otherToken)).andExpect(status().isNotFound());
        mvc.perform(post("/api/merchant/orders/" + id + "/confirm").header("Authorization", "Bearer " + otherToken)).andExpect(status().isNotFound());
    }

    @Test
    void contactDetailsAreMaskedOnceTheReportWindowHasPassedUnlessACaseIsOpen() throws Exception {
        String id = place(1);
        call(seller, post("/api/merchant/orders/" + id + "/reject"), Map.of("reason", "Đóng cửa"));
        call(seller, get("/api/merchant/orders/" + id), null).andExpect(jsonPath("$.contactMasked").value(false)).andExpect(jsonPath("$.customerPhone").value("0987654321"));

        jdbc.sql("update orders set finished_at = now() - interval '25 hours' where id = :i::uuid").param("i", id).update();
        call(seller, get("/api/merchant/orders/" + id), null).andExpect(jsonPath("$.contactMasked").value(true))
                .andExpect(jsonPath("$.customerPhone").value("098xxxx321")).andExpect(jsonPath("$.customerName").value("Khách Thử"));

        jdbc.sql("update orders set incident_hold = true where id = :i::uuid").param("i", id).update();
        call(seller, get("/api/merchant/orders/" + id), null).andExpect(jsonPath("$.contactMasked").value(false));
    }

    @Test
    void unpaidOrdersAreNeverShownToTheShop() throws Exception {
        String id = place(1);
        jdbc.sql("update orders set status = 'PENDING_PAYMENT' where id = :i::uuid").param("i", id).update();
        call(seller, get("/api/merchant/orders/" + id), null).andExpect(status().isNotFound());
        call(seller, get("/api/merchant/orders"), null).andExpect(jsonPath("$.total").value(0));
    }

    // --- helpers

    private int stock() {
        return jdbc.sql("select stock_quantity from menu_items where id = :i::uuid").param("i", dishId).query(Integer.class).single();
    }

    /** Places a COD order for {@code quantity} of the dish and returns its id. */
    private String place(int quantity) throws Exception {
        keySeq++;
        Map<String, Object> body = Map.of("vendorId", vendorId.toString(), "addressId", addressId, "paymentMethod", "COD",
                "items", List.of(Map.of("menuItemId", dishId, "quantity", quantity)));
        return JsonPath.read(call(customer, post("/api/orders"), body, "key-life-" + System.nanoTime() + keySeq).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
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
