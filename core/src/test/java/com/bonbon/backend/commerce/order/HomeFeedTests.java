package com.bonbon.backend.commerce.order;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.TestImages;
import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.identity.authentication.services.TokenService;
import com.bonbon.backend.commerce.order.services.HomeFeedService;
import com.bonbon.backend.shared.insight.InsightClient;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The customer home page: discounted dishes, display categories, the shop feed with and without a position, hidden and
 * favourite shops, shop logos. Each test gets its own leaf category and display category, and its own spot in the southern ocean,
 * so the shared database does not leak between tests.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class HomeFeedTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final double KM = 1 / 111.0;

    @Autowired
    MockMvc mvc;

    @Autowired
    UserRepository users;

    @Autowired
    TokenService tokens;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    HomeFeedService feed;

    /** Insight is a separate service; here it answers what each test says (nothing by default: the usual order). */
    @MockitoBean
    InsightClient insight;

    String leaf;
    String display;
    String admin;
    String customer;
    double baseLat;
    final double baseLng = 150.3;

    @BeforeEach
    void setUp() throws Exception {
        feed.clearCache();
        UUID parent = jdbc.sql("select id from categories where level = 2 order by name limit 1").query(UUID.class).single();
        leaf = jdbc.sql("insert into categories (parent_id, level, name) values (:p, 3, :n) returning id")
                .param("p", parent).param("n", "Lá feed " + System.nanoTime()).query(UUID.class).single().toString();
        admin = token(Role.ADMIN);
        customer = token(Role.CUSTOMER);
        display = JsonPath.read(call(admin, post("/api/display-categories"), Map.of("name", "Trà sữa", "leafIds", List.of(leaf)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        baseLat = -70 + (System.nanoTime() % 1000) * 0.01;
    }

    @Test
    void aDiscountShowsTheOriginalPriceAndTheWholePercentOff() throws Exception {
        String shop = shop("Quán giảm", baseLat, baseLng, 2, 40_000, 47_000);
        feedAt(baseLat, baseLng).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].shop.id").value(shop))
                .andExpect(jsonPath("$.items[0].dishes[0].price").value(40_000))
                .andExpect(jsonPath("$.items[0].dishes[0].originalPrice").value(47_000))
                .andExpect(jsonPath("$.items[0].dishes[0].discountPercent").value(14))   // 14.89 rounds down
                .andExpect(jsonPath("$.dealMaxPercent").value(14));

        // the original price has to be above what the customer pays
        String item = jdbc.sql("select id from menu_items where vendor_id = :v").param("v", UUID.fromString(shop)).query(UUID.class).single().toString();
        call(tokenOf(shop), patch("/api/merchant/menu-items/" + item), Map.of("originalPrice", 40_000))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ORIGINAL_PRICE_NOT_ABOVE"));
        call(tokenOf(shop), patch("/api/merchant/menu-items/" + item), Map.of("clearOriginalPrice", true))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sections[0].items[0].discountPercent").value(0));
    }

    @Test
    void withAPositionOnlyShopsWhoseRadiusCoversItNearestFirstTenAtATime() throws Exception {
        for (int i = 0; i < 11; i++) {
            shop("Gần " + i, baseLat + (0.1 + i * 0.05) * KM, baseLng, 2, 30_000, null);
        }
        shop("Ngoài", baseLat + 1.5 * KM, baseLng, 1, 30_000, null);   // 1.5 km away, delivers 1 km

        feedAt(baseLat, baseLng).andExpect(jsonPath("$.total").value(11))
                .andExpect(jsonPath("$.items.length()").value(10))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.items[0].shop.name").value("Gần 0"));
        feedAt(baseLat, baseLng, "page", "1").andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].shop.name").value("Gần 10"))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    void whereNoShopDeliversTheNearestShopsStillShowButOutOfArea() throws Exception {
        double lng = 120.7;   // a meridian no other test uses
        String near = shop("Xa một chút", baseLat + 3 * KM, lng, 1, 30_000, null);
        shop("Xa hơn", baseLat + 6 * KM, lng, 1, 30_000, null);

        feedAt(baseLat, lng).andExpect(jsonPath("$.outOfArea").value(true))
                .andExpect(jsonPath("$.items[0].shop.id").value(near))
                .andExpect(jsonPath("$.items[0].shop.distanceKm").value(org.hamcrest.Matchers.greaterThan(2.9)));
        // in range of one of them: the usual list, only that shop
        feedAt(baseLat + 2.5 * KM, lng).andExpect(jsonPath("$.outOfArea").value(false)).andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void withoutAPositionEveryShopBestRatedFirst() throws Exception {
        String few = shop("Một đánh giá 5 sao", baseLat, baseLng, 2, 30_000, null);
        String many = shop("Nhiều đánh giá 4.6", baseLat, baseLng, 2, 30_000, null);
        String low = shop("Ba sao", baseLat, baseLng, 2, 30_000, null);
        rate(few, 5, 1);
        rate(many, 460, 100);
        rate(low, 30, 10);

        mvc.perform(get("/api/feed").param("displayCategoryId", display)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[0].shop.id").value(many))
                .andExpect(jsonPath("$.items[1].shop.id").value(few))
                .andExpect(jsonPath("$.items[2].shop.id").value(low))
                .andExpect(jsonPath("$.items[0].shop.distanceKm").doesNotExist());
    }

    @Test
    void dealsListsOnlyDiscountedShopsBiggestFirst() throws Exception {
        shop("Không giảm", baseLat, baseLng, 2, 30_000, null);
        String ten = shop("Giảm 10", baseLat, baseLng, 2, 45_000, 50_000);
        String half = shop("Giảm 50", baseLat, baseLng, 2, 25_000, 50_000);

        feedAt(baseLat, baseLng, "deals", "true").andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].shop.id").value(half))
                .andExpect(jsonPath("$.items[1].shop.id").value(ten))
                .andExpect(jsonPath("$.dealMaxPercent").value(50));
    }

    @Test
    void aDisplayCategoryListsShopsWithDishesInItsLeaves() throws Exception {
        String in = shop("Trong danh mục", baseLat, baseLng, 2, 30_000, null);
        String other = jdbc.sql("select id from categories where level = 3 and active and id <> :l::uuid order by name limit 1")
                .param("l", leaf).query(UUID.class).single().toString();
        String out = shop("Ngoài danh mục", baseLat, baseLng, 2, 30_000, null);
        jdbc.sql("update menu_items set category_id = :c::uuid where vendor_id = :v").param("c", other).param("v", UUID.fromString(out)).update();
        feed.clearCache();

        mvc.perform(get("/api/display-categories")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + display + "')].name").value("Trà sữa"));
        mvc.perform(get("/api/feed").param("lat", String.valueOf(baseLat)).param("lng", String.valueOf(baseLng))
                        .param("displayCategoryId", display))
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].shop.id").value(in));

        // hidden display categories match nothing; only level-3 categories can be gathered
        call(admin, patch("/api/display-categories/" + display), Map.of("active", false)).andExpect(status().isOk());
        feed.clearCache();
        mvc.perform(get("/api/feed").param("displayCategoryId", display)).andExpect(jsonPath("$.total").value(0));
        String level2 = jdbc.sql("select id from categories where level = 2 limit 1").query(UUID.class).single().toString();
        call(admin, patch("/api/display-categories/" + display), Map.of("leafIds", List.of(level2)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("DISPLAY_CATEGORY_LEAF_INVALID"));
        call(customer, get("/api/display-categories/all"), null).andExpect(status().isForbidden());
    }

    @Test
    void aHiddenShopLeavesTheCustomersFeedForThirtyDaysAndAGuestSendsTheirOwn() throws Exception {
        String hidden = shop("Ẩn", baseLat, baseLng, 2, 30_000, null);
        String kept = shop("Giữ", baseLat + 0.2 * KM, baseLng, 2, 30_000, null);

        call(customer, put("/api/account/hidden-shops/" + hidden), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.hiddenUntil").exists());
        call(customer, feedRequest(baseLat, baseLng), null).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].shop.id").value(kept));
        // another customer still sees it; a guest leaves out what they hid on their phone
        feedAt(baseLat, baseLng).andExpect(jsonPath("$.total").value(2));
        feedAt(baseLat, baseLng, "hide", kept).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].shop.id").value(hidden));

        jdbc.sql("update hidden_shops set hidden_until = now() - interval '1 minute' where vendor_id = :v").param("v", UUID.fromString(hidden)).update();
        call(customer, feedRequest(baseLat, baseLng), null).andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void favouriteShopsComeWithTheirDishesNewestFirst() throws Exception {
        String a = shop("Yêu A", baseLat, baseLng, 2, 30_000, null);
        String b = shop("Yêu B", baseLat, baseLng, 2, 30_000, null);
        call(customer, put("/api/account/favorite-shops/" + a), null).andExpect(status().isNoContent());
        Thread.sleep(5);
        call(customer, put("/api/account/favorite-shops/" + b), null).andExpect(status().isNoContent());
        call(customer, put("/api/account/favorite-shops/" + b), null).andExpect(status().isNoContent());   // again: no change

        call(customer, get("/api/account/favorite-shops"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].shop.id").value(b))
                .andExpect(jsonPath("$[0].dishes[0].name").exists());
        call(customer, delete("/api/account/favorite-shops/" + b), null).andExpect(status().isNoContent());
        call(customer, get("/api/account/favorite-shops"), null).andExpect(jsonPath("$.length()").value(1));
        call(customer, put("/api/account/favorite-shops/" + UUID.randomUUID()), null)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VENDOR_NOT_FOUND"));
        mvc.perform(get("/api/account/favorite-shops")).andExpect(status().isUnauthorized());
    }

    @Test
    void aShopLogoShowsOnItsCard() throws Exception {
        String shop = shop("Có logo", baseLat, baseLng, 2, 30_000, null);
        MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", TestImages.PNG);
        mvc.perform(multipart("/api/merchant/shop/logo").file(file).with(r -> {
                    r.setMethod("PUT");
                    return r;
                }).header("Authorization", "Bearer " + tokenOf(shop)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.shop.logoUrl").exists());
        feedAt(baseLat, baseLng).andExpect(jsonPath("$.items[0].shop.logoUrl").exists());
        call(tokenOf(shop), delete("/api/merchant/shop/logo"), null).andExpect(jsonPath("$.shop.logoUrl").doesNotExist());
    }

    @Test
    void theHomePageFiltersNarrowTheSameList() throws Exception {
        String near = shop("Gần, 4.5 sao", baseLat, baseLng, 3, 30_000, null);
        String far = shop("Xa, 4.8 sao, giảm giá", baseLat + 2.5 * KM, baseLng, 3, 30_000, 40_000);
        String low = shop("Gần, 3 sao, có voucher", baseLat + KM, baseLng, 3, 30_000, null);
        rate(near, 45, 10);
        rate(far, 48, 10);
        rate(low, 30, 10);
        call(tokenOf(low), post("/api/merchant/vouchers"), Map.of("code", "GIAM10", "discountType", "PERCENT", "discountValue", 10,
                "validFrom", Instant.now().minusSeconds(60).toString(), "validTo", Instant.now().plusSeconds(3600).toString()))
                .andExpect(status().isCreated());
        feed.clearCache();

        feedAt(baseLat, baseLng).andExpect(jsonPath("$.items[*].shop.id", contains(near, low, far)));
        // a card carries the shop's vouchers usable now, for the deal chips under its rating
        feedAt(baseLat, baseLng).andExpect(jsonPath("$.items[1].deals[0].code").value("GIAM10")).andExpect(jsonPath("$.items[0].deals").isEmpty());
        feedAt(baseLat, baseLng, "sort", "RATING").andExpect(jsonPath("$.items[*].shop.id", contains(far, near, low)));
        feedAt(baseLat, baseLng, "highlyRated", "true").andExpect(jsonPath("$.items[*].shop.id", contains(near, far)));
        feedAt(baseLat, baseLng, "nearby", "true").andExpect(jsonPath("$.items[*].shop.id", contains(near, low)));
        // the search bar of a scope page: a shop's name or one of its dishes, accents ignored, within the same filters
        feedAt(baseLat, baseLng, "q", "co voucher").andExpect(jsonPath("$.items[*].shop.id", contains(low)));
        feedAt(baseLat, baseLng, "q", "sao", "nearby", "true").andExpect(jsonPath("$.items[*].shop.id", contains(near, low)));
        feedAt(baseLat, baseLng, "q", "x".repeat(101)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_QUERY"));
        feedAt(baseLat, baseLng, "promotions", "true").andExpect(jsonPath("$.items[*].shop.id", contains(low, far)));
        feedAt(baseLat, baseLng, "promotions", "true", "highlyRated", "true").andExpect(jsonPath("$.items[*].shop.id", contains(far)));
        feedAt(baseLat, baseLng, "sort", "SOMETHING").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_SORT"));
    }

    @Test
    void aBestSellerHasTenDeliveredOrdersInThirtyDays() throws Exception {
        String busy = shop("Đắt khách", baseLat, baseLng, 3, 30_000, null);
        String quiet = shop("Vắng khách", baseLat, baseLng, 3, 30_000, null);
        orders(busy, 10, "DELIVERED", 1);
        orders(quiet, 9, "DELIVERED", 1);
        orders(quiet, 5, "DELIVERED", 40);
        orders(quiet, 5, "CANCELLED", 1);
        feed.clearCache();

        feedAt(baseLat, baseLng, "bestSellers", "true").andExpect(jsonPath("$.items[*].shop.id", contains(busy)));
    }

    @Test
    void severalDisplayCategoriesListShopsInAnyOfThem() throws Exception {
        String inFirst = shop("Danh mục một", baseLat, baseLng, 3, 30_000, null);
        UUID parent = jdbc.sql("select id from categories where level = 2 order by name limit 1").query(UUID.class).single();
        String otherLeaf = jdbc.sql("insert into categories (parent_id, level, name) values (:p, 3, :n) returning id")
                .param("p", parent).param("n", "Lá khác " + System.nanoTime()).query(UUID.class).single().toString();
        String otherDisplay = JsonPath.read(call(admin, post("/api/display-categories"), Map.of("name", "Bún", "leafIds", List.of(otherLeaf)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String savedLeaf = leaf;
        leaf = otherLeaf;
        String inSecond = shop("Danh mục hai", baseLat, baseLng, 3, 30_000, null);
        leaf = savedLeaf;

        mvc.perform(get("/api/feed").param("lat", String.valueOf(baseLat)).param("lng", String.valueOf(baseLng)).param("displayCategoryId", display))
                .andExpect(jsonPath("$.items[*].shop.id", contains(inFirst)));
        mvc.perform(get("/api/feed").param("lat", String.valueOf(baseLat)).param("lng", String.valueOf(baseLng))
                .param("displayCategoryId", display, otherDisplay)).andExpect(jsonPath("$.items[*].shop.id", containsInAnyOrder(inFirst, inSecond)));
    }

    // --- helpers

    private static final String ORDER_SQL = """
            insert into orders (customer_id, vendor_id, vendor_name, status, payment_method, delivery_name, delivery_phone, delivery_address,
                                delivery_lat, delivery_lng, items_total, delivery_fee, grand_total, idempotency_key, placed_at)
            values (:c, :v, 'Quán', :s, 'COD', 'Khách', '0912345678', 'Địa chỉ', 0, 0, 30000, 10000, 40000, gen_random_uuid()::text, :at)""";

    @Test
    void theAssistantSuggestsOnlyDishesThatDeliverHere() throws Exception {
        double lng = 95.3;   // a meridian no other test uses
        String shop = shop("Quán AI", baseLat, lng, 2, 35_000, null);
        Map<String, Object> ask = Map.of("lat", baseLat, "lng", lng, "messages", List.of(Map.of("role", "USER", "text", "Trưa nay ăn gì?")));
        // nothing narrows the choice: the home page's first dishes, at once, without the model
        call(customer, post("/api/assistant/chat"), ask).andExpect(status().isOk())
                .andExpect(jsonPath("$.outOfArea").value(false))
                .andExpect(jsonPath("$.intent").value("DISH")).andExpect(jsonPath("$.source").value("RULE"))
                .andExpect(jsonPath("$.dishes.length()").value(1))
                .andExpect(jsonPath("$.dishes[0].dish.name").value("Quán AI món"))
                .andExpect(jsonPath("$.dishes[0].shop.id").value(shop));

        // a dish named with a budget: matched by words, no model
        call(customer, post("/api/assistant/chat"), say(lng, "Có món AI nào dưới 50k không?")).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("RULE"))
                .andExpect(jsonPath("$.reply").value("Có mấy món hợp ý bạn nè: Quán AI món (35k, Quán AI)."));

        // a vague wish goes to the model (the fake one picks the first code), and the same question again is answered from the cache
        call(customer, post("/api/assistant/chat"), say(lng, "Món gì nóng hổi?")).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("MODEL"))
                .andExpect(jsonPath("$.reply").value("Bạn thử món này nhé."))   // the dish code is taken out of the text
                .andExpect(jsonPath("$.dishes[0].shop.id").value(shop));
        call(customer, post("/api/assistant/chat"), say(lng, "món gì NÓNG hổi")).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("CACHE")).andExpect(jsonPath("$.dishes[0].shop.id").value(shop));

        // nobody delivers 50 km away: no dishes
        call(customer, post("/api/assistant/chat"), Map.of("lat", baseLat + 50 * KM, "lng", lng, "messages", ask.get("messages")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outOfArea").value(true)).andExpect(jsonPath("$.dishes.length()").value(0));

        // the last word has to be the customer's, and a guest cannot ask
        call(customer, post("/api/assistant/chat"), Map.of("lat", baseLat, "lng", lng, "messages", List.of(
                Map.of("role", "USER", "text", "Ăn gì?"), Map.of("role", "ASSISTANT", "text", "Phở nhé."))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CONVERSATION"));
        mvc.perform(post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(ask)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void theAssistantAnswersSmallTalkOrdersAndShopsByRules() throws Exception {
        double lng = 95.7;
        String shop = shop("Bún Chả Hương Liên", baseLat, lng, 2, 40_000, null);
        call(customer, post("/api/assistant/chat"), say(lng, "Xin chào bạn ơi!")).andExpect(status().isOk())
                .andExpect(jsonPath("$.intent").value("GREETING")).andExpect(jsonPath("$.source").value("RULE"));
        call(customer, post("/api/assistant/chat"), say(lng, "cảm ơn nhé")).andExpect(jsonPath("$.intent").value("THANKS"));
        call(customer, post("/api/assistant/chat"), say(lng, "Bạn làm được gì?")).andExpect(jsonPath("$.intent").value("ABOUT"));
        call(customer, post("/api/assistant/chat"), Map.of("lat", baseLat, "lng", lng, "messages", List.of(
                Map.of("role", "USER", "text", "Có bún chả không?"), Map.of("role", "ASSISTANT", "text", "Có nè."),
                Map.of("role", "USER", "text", "Nãy tôi hỏi gì vậy?"))))
                .andExpect(jsonPath("$.intent").value("HISTORY")).andExpect(jsonPath("$.reply").value("Bạn đã hỏi: “Có bún chả không?”."));
        call(customer, post("/api/assistant/chat"), say(lng, "Đơn của tôi đâu rồi?"))
                .andExpect(jsonPath("$.intent").value("MY_ORDER")).andExpect(jsonPath("$.link").doesNotExist());
        call(customer, post("/api/assistant/chat"), say(lng, "Bún chả Hương Liên phí ship bao nhiêu?")).andExpect(status().isOk())
                .andExpect(jsonPath("$.intent").value("SHOP_INFO"))
                .andExpect(jsonPath("$.reply").value("Bún Chả Hương Liên: phí giao 10k."))
                .andExpect(jsonPath("$.link.kind").value("SHOP")).andExpect(jsonPath("$.link.id").value(shop));
        call(customer, post("/api/assistant/chat"), say(lng, "Quán nào gần nhất?"))
                .andExpect(jsonPath("$.intent").value("SHOP_INFO")).andExpect(jsonPath("$.link.id").value(shop));
    }

    @Test
    void administratorsSeeWhatIsAskedAndSaveAnswers() throws Exception {
        double lng = 96.1;
        shop("Quán Mẫu", baseLat, lng, 2, 30_000, null);
        String question = "Bonbon giao tới mấy giờ " + System.nanoTime();
        call(admin, put("/api/assistant/saved-answers"), Map.of("question", question, "answer", "Tuỳ quán bạn nhé.")).andExpect(status().isOk());
        call(customer, post("/api/assistant/chat"), say(lng, question.toUpperCase() + "?")).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("SAVED")).andExpect(jsonPath("$.reply").value("Tuỳ quán bạn nhé."));
        call(admin, get("/api/assistant/usage").param("days", "1"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.topQuestions[?(@.question == '%s?')].saved".formatted(question.toUpperCase())).value(contains(true)));
        call(customer, get("/api/assistant/usage"), null).andExpect(status().isForbidden());
        call(admin, get("/api/assistant/usage").param("days", "91"), null).andExpect(status().isBadRequest());
    }

    private Map<String, Object> say(double lng, String text) {
        return Map.of("lat", baseLat, "lng", lng, "messages", List.of(Map.of("role", "USER", "text", text)));
    }

    private void orders(String shopId, int count, String status, int daysAgo) {
        UUID owner = jdbc.sql("select owner_user_id from vendors where id = :v").param("v", UUID.fromString(shopId)).query(UUID.class).single();
        for (int i = 0; i < count; i++) {
            jdbc.sql(ORDER_SQL).param("c", owner).param("v", UUID.fromString(shopId)).param("s", status)
                    .param("at", java.sql.Timestamp.from(Instant.now().minusSeconds(daysAgo * 86_400L))).update();
        }
    }

    @Test
    void insightOrdersASignedInCustomersPlainListAndPutsTheDishesThatFitFirst() throws Exception {
        double lng = 140.3;   // a meridian no other test uses
        List<String> shops = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            shops.add(shop("Riêng " + i, baseLat + (0.1 + i * 0.05) * KM, lng, 2, 30_000, null));
        }
        // the farthest shop has a second dish, the one that fits the customer
        String fits = secondDish(shops.get(11), "Bún bò hợp ý");
        Map<UUID, Double> scores = new java.util.HashMap<>();
        for (int i = 0; i < 12; i++) {
            scores.put(UUID.fromString(shops.get(i)), (double) i);   // the reverse of nearest first
        }
        org.mockito.Mockito.when(insight.rankHome(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Optional.of(new InsightClient.HomeRanking(scores, Map.of(UUID.fromString(shops.get(11)), List.of(UUID.fromString(fits))))));

        call(customer, plainFeed(lng, 0), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].shop.id").value(shops.get(11)))
                .andExpect(jsonPath("$.items[0].dishes[0].id").value(fits))
                .andExpect(jsonPath("$.items[9].shop.id").value(shops.get(2)));
        // "load more" keeps that order without asking again: nothing repeated, nothing skipped
        call(customer, plainFeed(lng, 1), null)
                .andExpect(jsonPath("$.items[*].shop.id", contains(shops.get(1), shops.get(0))));
        org.mockito.Mockito.verify(insight, org.mockito.Mockito.times(1)).rankHome(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any());

        // a guest, or a list narrowed by the customer, keeps the usual order and insight is not asked
        mvc.perform(plainFeed(lng, 0)).andExpect(jsonPath("$.items[0].shop.id").value(shops.get(0)));
        call(customer, plainFeed(lng, 0).param("sort", "RATING"), null).andExpect(status().isOk());
        org.mockito.Mockito.verify(insight, org.mockito.Mockito.times(1)).rankHome(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void whenInsightCannotAnswerTheListIsTheUsualOne() throws Exception {
        double lng = 141.3;
        String near = shop("Gần riêng", baseLat + 0.1 * KM, lng, 2, 30_000, null);
        shop("Xa riêng", baseLat + 0.5 * KM, lng, 2, 30_000, null);
        call(customer, plainFeed(lng, 0), null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].shop.id").value(near));
    }

    private MockHttpServletRequestBuilder plainFeed(double lng, int page) {
        return get("/api/feed").param("lat", String.valueOf(baseLat)).param("lng", String.valueOf(lng)).param("page", String.valueOf(page));
    }

    private String secondDish(String shopId, String name) throws Exception {
        String section = jdbc.sql("select id from menu_sections where vendor_id = :v limit 1").param("v", UUID.fromString(shopId)).query(UUID.class).single().toString();
        call(tokenOf(shopId), post("/api/merchant/menu-items"), Map.of("sectionId", section, "categoryId", leaf, "name", name, "price", 45_000))
                .andExpect(status().isCreated());
        feed.clearCache();
        return jdbc.sql("select id from menu_items where vendor_id = :v and name = :n").param("v", UUID.fromString(shopId)).param("n", name)
                .query(UUID.class).single().toString();
    }

    private final Map<String, String> tokensByShop = new java.util.HashMap<>();

    private String tokenOf(String shopId) {
        return tokensByShop.get(shopId);
    }

    private void rate(String shopId, int sum, int count) {
        jdbc.sql("update vendors set rating_sum = :s, rating_count = :c where id = :v")
                .param("s", sum).param("c", count).param("v", UUID.fromString(shopId)).update();
        feed.clearCache();
    }

    private String shop(String name, double lat, double lng, double radiusKm, int price, Integer originalPrice) throws Exception {
        User u = new User("feed-" + System.nanoTime() + "@example.com", null, "Chủ quán");
        u.addRole(Role.SELLER);
        u.markEmailVerified();
        u = users.saveAndFlush(u);
        String token = tokens.issue(u, Role.SELLER, Instant.now()).accessToken();
        call(token, put("/api/merchant/shop/steps/1"), com.bonbon.backend.ShopAddress.step1(name, "0912345678", "b@example.com")).andExpect(status().isOk());
        call(token, put("/api/merchant/shop/steps/2"), Map.of("openingHours", allWeek(), "deliveryRadiusKm", radiusKm,
                "deliveryFee", 10000)).andExpect(status().isOk());
        jdbc.sql("update vendors set status = 'APPROVED', decided_at = now(), lat = :la, lng = :ln where owner_user_id = :o")
                .param("la", lat).param("ln", lng).param("o", u.getId()).update();
        String section = JsonPath.read(call(token, post("/api/merchant/menu-sections"), Map.of("name", "Món"))
                .andReturn().getResponse().getContentAsString(), "$.sections[0].id");
        Map<String, Object> dish = new java.util.HashMap<>(Map.of("sectionId", section, "categoryId", leaf, "name", name + " món", "price", price));
        if (originalPrice != null) {
            dish.put("originalPrice", originalPrice);
        }
        call(token, post("/api/merchant/menu-items"), dish).andExpect(status().isCreated());
        String id = jdbc.sql("select id from vendors where owner_user_id = :o").param("o", u.getId()).query(UUID.class).single().toString();
        tokensByShop.put(id, token);
        feed.clearCache();
        return id;
    }

    private MockHttpServletRequestBuilder feedRequest(double lat, double lng) {
        return get("/api/feed").param("lat", String.valueOf(lat)).param("lng", String.valueOf(lng)).param("displayCategoryId", display);
    }

    private ResultActions feedAt(double lat, double lng, String... params) throws Exception {
        MockHttpServletRequestBuilder request = feedRequest(lat, lng);
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    private String token(Role role) {
        User user = new User(role.name().toLowerCase() + "-feed-" + System.nanoTime() + "@example.com", null, "Người dùng");
        user.addRole(role);
        user.markEmailVerified();
        return tokens.issue(users.saveAndFlush(user), role, Instant.now()).accessToken();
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
        request.header("Authorization", "Bearer " + token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        return mvc.perform(request);
    }
}
