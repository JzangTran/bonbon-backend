package com.bonbon.backend.commerce.settlement;

import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.identity.authentication.services.TokenService;
import com.bonbon.backend.shared.geo.Geocoder;
import com.bonbon.backend.shared.persistence.ActorType;
import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.events.OrderStatusChanged;
import com.bonbon.backend.commerce.settlement.services.LedgerService;
import com.bonbon.backend.commerce.order.services.OrderTimers;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A shop reading its own money: balance, statements and the ledger behind them (backend#86). */
@SpringBootTest(properties = "bonbon.settlement.hold-hours=24")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class PayoutTests {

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
    OrderTimers timers;

    @Autowired
    LedgerService ledger;

    @Autowired
    SystemSettingsService systemSettings;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    com.bonbon.backend.shared.crypto.FieldCipher cipher;

    @Autowired
    com.bonbon.backend.commerce.settlement.services.PayoutService payouts;

    String admin;
    String seller;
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

        UUID sellerId = newUser("seller", Role.SELLER);
        seller = tokenOf(sellerId, Role.SELLER);
        String place = geocoder.autocomplete("Toà S2", null, null).get(0).placeId();
        call(seller, put("/api/merchant/shop/steps/1"), com.bonbon.backend.ShopAddress.step1("Quán Đối Soát", "0912345678", "q@example.com"));
        call(seller, put("/api/merchant/shop/steps/2"), Map.of("openingHours", allWeek(), "deliveryRadiusKm", 2, "deliveryFee", 10000));
        jdbc.sql("update vendors set status = 'APPROVED', decided_at = now(), lat = :la, lng = :ln where owner_user_id = :o")
                .param("la", lat).param("ln", lng).param("o", sellerId).update();
        vendorId = jdbc.sql("select id from vendors where owner_user_id = :o").param("o", sellerId).query(UUID.class).single();
        String section = JsonPath.read(call(seller, post("/api/merchant/menu-sections"), Map.of("name", "Món")).andReturn().getResponse().getContentAsString(), "$.sections[0].id");
        dishId = JsonPath.read(call(seller, post("/api/merchant/menu-items"), Map.of("sectionId", section, "categoryId", leaf, "name", "Cơm sườn",
                "price", 40000, "stockQuantity", 50)).andReturn().getResponse().getContentAsString(), "$.sections[0].items[0].id");

        customerId = newUser("customer", Role.CUSTOMER);
        customer = tokenOf(customerId, Role.CUSTOMER);
        addressId = JsonPath.read(call(customer, post("/api/account/addresses"), Map.of("label", "Nhà", "placeId", place, "recipientName", "Trần Văn An",
                "recipientPhone", "0987654321", "makeDefault", true)).andReturn().getResponse().getContentAsString(), "$.id");
        admin = tokenOf(newUser("admin", Role.ADMIN), Role.ADMIN);
        jdbc.sql("update addresses set lat = :la, lng = :ln where id = :i::uuid").param("la", lat + 0.003).param("ln", lng).param("i", addressId).update();
    }


    @Test
    void anOnlineEarningIsPendingForTwentyFourHoursThenPayable() throws Exception {
        deliver(paidOrder(1));
        call(seller, get("/api/merchant/earnings"), null).andExpect(jsonPath("$.balance").value(46_000)).andExpect(jsonPath("$.pending").value(46_000))
                .andExpect(jsonPath("$.payable").value(0));
        call(seller, post("/api/merchant/earnings/payout-requests"), Map.of()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_RECEIVING_ACCOUNT"));
        giveAccount();
        call(seller, post("/api/merchant/earnings/payout-requests"), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYOUT_EXCEEDS_PAYABLE"));

        age();
        call(seller, get("/api/merchant/earnings"), null).andExpect(jsonPath("$.pending").value(0)).andExpect(jsonPath("$.payable").value(46_000));
    }

    @Test
    void theShopRequestsAPayoutAndTheAdminPaysIt() throws Exception {
        giveAccount();
        deliver(paidOrder(1));
        age();

        call(seller, post("/api/merchant/earnings/payout-requests"), Map.of("amount", 60_000)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYOUT_EXCEEDS_PAYABLE"));
        String id = JsonPath.read(call(seller, post("/api/merchant/earnings/payout-requests"), Map.of("amount", 30_000)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REQUESTED")).andReturn().getResponse().getContentAsString(), "$.id");
        call(seller, post("/api/merchant/earnings/payout-requests"), Map.of("amount", 1_000)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYOUT_ALREADY_REQUESTED"));

        call(admin, get("/api/settlement/payout-requests"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == '" + id + "')].account.accountNumber").value("0123456789"))
                .andExpect(jsonPath("$.items[?(@.id == '" + id + "')].amount").value(30_000));
        call(seller, get("/api/settlement/payout-requests"), null).andExpect(status().isForbidden());
        call(seller, post("/api/settlement/payout-requests/" + id + "/pay"), Map.of("bankReference", "FT-PAY-1")).andExpect(status().isForbidden());

        call(admin, post("/api/settlement/payout-requests/" + id + "/pay"), Map.of("bankReference", "FT-PAY-1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID")).andExpect(jsonPath("$.bankReference").value("FT-PAY-1"));
        call(admin, post("/api/settlement/payout-requests/" + id + "/pay"), Map.of("bankReference", "FT-PAY-2")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYOUT_NOT_OPEN"));
        call(seller, get("/api/merchant/earnings"), null).andExpect(jsonPath("$.balance").value(16_000)).andExpect(jsonPath("$.payable").value(16_000));
        call(seller, get("/api/merchant/earnings/payout-requests"), null).andExpect(jsonPath("$.items[0].status").value("PAID"));
        // A new request is possible again, and without an amount takes everything payable.
        call(seller, post("/api/merchant/earnings/payout-requests"), null).andExpect(status().isCreated()).andExpect(jsonPath("$.amount").value(16_000));
    }

    @Test
    void theShopCanCancelAnOpenRequest() throws Exception {
        giveAccount();
        deliver(paidOrder(1));
        age();
        String id = JsonPath.read(call(seller, post("/api/merchant/earnings/payout-requests"), null).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        call(seller, delete("/api/merchant/earnings/payout-requests/" + id), null).andExpect(status().isNoContent());
        call(seller, delete("/api/merchant/earnings/payout-requests/" + id), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYOUT_NOT_OPEN"));
        call(admin, post("/api/settlement/payout-requests/" + id + "/pay"), Map.of("bankReference", "FT-X")).andExpect(status().isConflict());
        call(seller, delete("/api/merchant/earnings/payout-requests/" + UUID.randomUUID()), null).andExpect(status().isNotFound());
    }

    @Test
    void aShopOnAScheduleGetsARequestMadeForIt() throws Exception {
        giveAccount();
        call(seller, put("/api/merchant/earnings/payout-settings"), Map.of("mode", "BOGUS")).andExpect(status().isBadRequest());
        call(seller, put("/api/merchant/earnings/payout-settings"), Map.of("mode", "DAILY")).andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("DAILY"));
        call(seller, get("/api/merchant/earnings/payout-settings"), null).andExpect(jsonPath("$.mode").value("DAILY")).andExpect(jsonPath("$.account.accountNumber").value("0123456789"));

        // Nothing payable yet: skipped.
        payouts.runScheduled(Instant.now());
        call(seller, get("/api/merchant/earnings/payout-requests"), null).andExpect(jsonPath("$.total").value(0));

        deliver(paidOrder(1));
        age();
        payouts.runScheduled(Instant.now());
        call(seller, get("/api/merchant/earnings/payout-requests"), null).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].source").value("SCHEDULE")).andExpect(jsonPath("$.items[0].amount").value(46_000));
        // An open request is not doubled.
        payouts.runScheduled(Instant.now());
        call(seller, get("/api/merchant/earnings/payout-requests"), null).andExpect(jsonPath("$.total").value(1));
    }

    private void giveAccount() {
        jdbc.sql("""
                insert into vendor_payout_accounts (vendor_id, bank_name, account_number_encrypted, account_last4, account_holder_name, created_by_type)
                values (:v, 'Vietcombank', :n, '6789', 'NGUYEN VAN QUAN', 'SYSTEM')""")
                .param("v", vendorId).param("n", cipher.encrypt("0123456789")).update();
    }

    /** Moves the shop's earnings past the 24 hour hold. */
    private void age() {
        // The ledger refuses updates; lift that for this one backdating.
        jdbc.sql("alter table ledger_entries disable trigger user").update();
        try {
            jdbc.sql("update ledger_entries set created_at = now() - interval '25 hours' where vendor_id = :v").param("v", vendorId).update();
        } finally {
            jdbc.sql("alter table ledger_entries enable trigger user").update();
        }
    }

    // --- scenario helpers

    private ResultActions record(String type, long amount, String reference, String note, String idempotencyKey) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("type", type);
        body.put("amount", amount);
        if (reference != null) {
            body.put("reference", reference);
        }
        if (note != null) {
            body.put("note", note);
        }
        return call(admin, post("/api/settlement/vendors/" + vendorId + "/entries"), body, idempotencyKey);
    }

    private String key() {
        return "earn-" + UUID.randomUUID();
    }

    private void cashDelivered() throws Exception {
        deliver(placeCod(1));
    }

    private String placeCod(int quantity) throws Exception {
        keySeq++;
        Map<String, Object> body = Map.of("vendorId", vendorId.toString(), "addressId", addressId, "paymentMethod", "COD",
                "items", List.of(Map.of("menuItemId", dishId, "quantity", quantity)));
        return JsonPath.read(call(customer, post("/api/orders"), body, "key-earn-cod-" + System.nanoTime() + keySeq).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String paidOrder(int quantity) throws Exception {
        String id = placeOnline(quantity);
        ipn(providerOrderId(id), 40000L * quantity + 10000, 0).andExpect(status().isOk());
        return id;
    }

    private void deliver(String id) throws Exception {
        call(seller, post("/api/merchant/orders/" + id + "/confirm"), null).andExpect(status().isOk());
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "PREPARING")).andExpect(status().isOk());
        call(seller, post("/api/merchant/orders/" + id + "/status"), Map.of("to", "OUT_FOR_DELIVERY")).andExpect(status().isOk());
        call(customer, post("/api/orders/" + id + "/received"), null).andExpect(status().isOk());
    }

    // --- helpers

    private int stock() {
        return jdbc.sql("select stock_quantity from menu_items where id = :d::uuid").param("d", dishId).query(Integer.class).single();
    }

    private Instant placedAt(String orderId) {
        return jdbc.sql("select placed_at from orders where id = :o::uuid").param("o", orderId).query((rs, n) -> rs.getTimestamp(1).toInstant()).single();
    }

    private int history(String orderId) {
        return jdbc.sql("select count(*) from order_status_history where order_id = :o::uuid").param("o", orderId).query(Integer.class).single();
    }

    private int notifications(String audience) {
        return jdbc.sql("select count(*) from notifications where audience = :a and recipient_id = :r")
                .param("a", audience).param("r", audience.equals("SHOP") ? sellerUserId() : customerId).query(Integer.class).single();
    }

    private UUID sellerUserId() {
        return jdbc.sql("select owner_user_id from vendors where id = :v").param("v", vendorId).query(UUID.class).single();
    }


    private String placeOnline(int quantity) throws Exception {
        keySeq++;
        Map<String, Object> body = Map.of("vendorId", vendorId.toString(), "addressId", addressId, "paymentMethod", "ONLINE",
                "items", List.of(Map.of("menuItemId", dishId, "quantity", quantity)));
        return JsonPath.read(call(customer, post("/api/orders"), body, "key-pay-" + System.nanoTime() + keySeq).andExpect(status().isCreated())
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

    /** The order number a bank transfer must carry. */
    private String providerOrderId(String orderId) {
        return jdbc.sql("select number::text from orders where id = :o::uuid").param("o", orderId).query(String.class).single();
    }

    /** What SePay posts when the customer's transfer reaches Bonbon's account. */
    private ResultActions ipn(String orderNumber, long amount, int resultCode) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", System.nanoTime());
        body.put("transferType", "in");
        body.put("transferAmount", amount);
        body.put("content", "BONBON" + orderNumber);
        body.put("accountNumber", "0000000000");
        return mvc.perform(post("/api/payments/sepay").header("Authorization", "Apikey test-sepay-key")
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)));
    }
}
