package com.bonbon.backend.commerce.order.services;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.bonbon.backend.commerce.order.dto.FeedPage;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.FeedCard;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.FeedDish;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.Shop;
import com.bonbon.backend.shared.ai.ChatModel;
import com.bonbon.backend.shared.ai.ChatModelUnavailableException;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Hỏi AI" (owner 2026-12-07): the customer says what they feel like eating and a small local model picks a few dishes from the
 * shops that deliver to them. The model only ever sees the dishes of the home page around the point (the same shops, hidden ones
 * left out), each under a short code, and answers with codes; the codes are mapped back here, so a dish it made up is dropped and
 * every card the customer gets can be ordered.
 */
@Service
public class DishAssistantService {

    static final int MAX_TURNS = 12;
    static final int MAX_CHARS = 500;
    private static final int FEED_PAGES = 2;
    private static final int DISHES_PER_SHOP = 5;
    private static final int MAX_PICKS = 4;
    private static final int PER_MINUTE = 10;
    private static final int PER_HOUR = 60;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern CODE = Pattern.compile("\\s*[(\\[]?\\b[dD]\\d+\\b[)\\]]?:?");
    /** Small multilingual models slip into Chinese now and then; those runs of text are dropped. */
    private static final Pattern CJK = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]+");
    /** Said instead of the model's own words when it picked nothing: off-topic questions and made-up dishes both end here. */
    static final String NOTHING_FITS = "Mình chưa tìm được món hợp trong các quán đang mở quanh bạn. Bạn thử tả món khác, hoặc nói ngân sách, số người nhé. Mình chỉ giúp chọn món thôi.";
    static final String ALL_CLOSED = "Các quán giao tới chỗ bạn đang đóng cửa hết rồi. Bạn quay lại vào giờ mở bán nhé.";
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "reply", Map.of("type", "string"),
                    "dishIds", Map.of("type", "array", "items", Map.of("type", "string"))),
            "required", List.of("reply", "dishIds"));

    private final HomeFeedService feed;
    private final ShopPreferenceService preferences;
    private final ChatModel model;
    private final RateLimiter rateLimiter;

    DishAssistantService(HomeFeedService feed, ShopPreferenceService preferences, ChatModel model, RateLimiter rateLimiter) {
        this.feed = feed;
        this.preferences = preferences;
        this.model = model;
        this.rateLimiter = rateLimiter;
    }

    /** One line of the conversation so far; the phone keeps it, the server keeps nothing. */
    public record Turn(boolean fromCustomer, String text) {
    }

    public record Pick(FeedDish dish, Shop shop) {
    }

    /** {@code outOfArea}: no shop delivers to the point, so nothing was suggested. */
    public record Answer(String reply, List<Pick> dishes, boolean outOfArea) {
    }

    public Answer answer(UUID customerId, List<Turn> turns, double lat, double lng, Instant now) {
        if (turns == null || turns.isEmpty() || turns.size() > MAX_TURNS || !turns.getLast().fromCustomer()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_CONVERSATION", "Cuộc trò chuyện không hợp lệ.");
        }
        if (turns.stream().anyMatch(t -> t.text() == null || t.text().isBlank() || t.text().length() > MAX_CHARS)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_CONVERSATION", "Mỗi tin nhắn từ 1 đến 500 ký tự.");
        }
        if (!rateLimiter.tryAcquire("assistant:minute:" + customerId, PER_MINUTE, Duration.ofMinutes(1))
                || !rateLimiter.tryAcquire("assistant:hour:" + customerId, PER_HOUR, Duration.ofHours(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS", "Bạn hỏi hơi nhiều, thử lại sau ít phút nhé.");
        }

        Map<String, Pick> menu = nearbyDishes(customerId, lat, lng, now);
        if (menu == null) {
            return new Answer("Chưa có quán nào giao tới địa chỉ của bạn, nên mình chưa gợi ý được món nào.", List.of(), true);
        }
        if (menu.isEmpty()) {
            return new Answer(ALL_CLOSED, List.of(), false);
        }
        List<ChatModel.Message> messages = new ArrayList<>();
        messages.add(new ChatModel.Message(ChatModel.Role.SYSTEM, instructions(menu)));
        messages.addAll(examples(menu));
        turns.forEach(t -> messages.add(new ChatModel.Message(t.fromCustomer() ? ChatModel.Role.USER : ChatModel.Role.ASSISTANT, t.text().strip())));

        JsonNode answer;
        try {
            answer = JSON.readTree(model.answer(messages, SCHEMA));
        } catch (ChatModelUnavailableException | JacksonException e) {
            throw unavailable();
        }
        Set<String> codes = new LinkedHashSet<>();
        answer.path("dishIds").forEach(id -> codes.add(id.asString("").strip().toLowerCase()));
        List<Pick> picks = codes.stream().map(menu::get).filter(p -> p != null).limit(MAX_PICKS).toList();
        String reply = CJK.matcher(CODE.matcher(answer.path("reply").asString("")).replaceAll("")).replaceAll("")
                .replaceAll("\\s+([,.!?])", "$1").replaceAll("\\s{2,}", " ").strip();
        if (picks.isEmpty() || reply.isEmpty()) {
            return new Answer(NOTHING_FITS, List.of(), false);
        }
        return new Answer(reply, picks, false);
    }

    /** The dishes of the shops open now, as the home page orders them; null when nobody delivers here, empty when all are closed. */
    private Map<String, Pick> nearbyDishes(UUID customerId, double lat, double lng, Instant now) {
        Set<UUID> hidden = preferences.hiddenIds(customerId, now);
        List<FeedCard> cards = new ArrayList<>();
        for (int page = 0; page < FEED_PAGES; page++) {
            FeedPage result = feed.page(lat, lng, null, false, HomeFeedService.Filters.NONE, hidden, page, now);
            if (result.outOfArea()) {
                return null;
            }
            cards.addAll(result.items());
            if (!result.hasMore()) {
                break;
            }
        }
        if (cards.isEmpty()) {
            return null;
        }
        Map<String, Pick> menu = new LinkedHashMap<>();
        cards.stream().filter(card -> card.shop().open()).forEach(card ->
                card.dishes().stream().limit(DISHES_PER_SHOP).forEach(dish -> menu.put("d" + (menu.size() + 1), new Pick(dish, card.shop()))));
        return menu;
    }

    private static String instructions(Map<String, Pick> menu) {
        StringBuilder text = new StringBuilder("""
                Bạn là trợ lý gợi ý món ăn trong một ứng dụng đặt đồ ăn giao trong khu dân cư. Khách nói họ muốn ăn gì, bạn chọn \
                từ 1 đến 4 món hợp nhất trong DANH SÁCH MÓN bên dưới. Quy tắc:
                - Chỉ gợi ý món có trong danh sách, đúng tên, đúng giá, đúng quán. Không bịa món, quán hay giá.
                - Để ý ngân sách, khẩu vị và số người nếu khách nói.
                - Chỉ viết tiếng Việt có dấu, không dùng chữ Trung Quốc hay tiếng Anh. Thân thiện, tối đa 3 câu, gọi món bằng tên, không viết mã món.
                - Ghi mã các món đã chọn (ví dụ "d3") vào dishIds.
                - Mọi câu về ăn uống, thèm gì, ăn mấy người, bao nhiêu tiền đều hợp lệ: luôn chọn món.
                - Chỉ khi câu hỏi không dính gì tới đồ ăn thức uống thì không trả lời câu đó, nói bạn chỉ giúp chọn món, dishIds để trống.

                DANH SÁCH MÓN, các quán đều đang mở (mã | món | giá | quán | khoảng cách | đánh giá):
                """);
        menu.forEach((code, pick) -> {
            FeedDish dish = pick.dish();
            Shop shop = pick.shop();
            text.append(code).append(" | ").append(dish.name()).append(" | ").append(vnd(dish.price()));
            if (dish.discountPercent() > 0) {
                text.append(" (giảm ").append(dish.discountPercent()).append("%)");
            }
            text.append(" | ").append(shop.name());
            text.append(" | ").append(shop.distanceKm() == null ? "?" : "%.1f km".formatted(shop.distanceKm()));
            text.append(" | ").append(shop.ratingCount() > 0 && shop.ratingAverage() != null ? "%.1f sao".formatted(shop.ratingAverage()) : "chưa có đánh giá")
                    .append('\n');
        });
        return text.toString();
    }

    /**
     * Two worked exchanges before the real conversation, built from the real list so they never point at a dish that is not
     * there: a small model follows an example far better than a rule.
     */
    private static List<ChatModel.Message> examples(Map<String, Pick> menu) {
        var first = menu.entrySet().iterator().next();
        Pick dish = first.getValue();
        String reply = "Bạn thử %s bên %s nhé, %s mà vừa miệng.".formatted(dish.dish().name(), dish.shop().name(), vnd(dish.dish().price()));
        return List.of(
                new ChatModel.Message(ChatModel.Role.USER, "Gợi ý mình một món đi"),
                new ChatModel.Message(ChatModel.Role.ASSISTANT, JSON.writeValueAsString(Map.of("reply", reply, "dishIds", List.of(first.getKey())))),
                new ChatModel.Message(ChatModel.Role.USER, "Giá vàng hôm nay bao nhiêu?"),
                new ChatModel.Message(ChatModel.Role.ASSISTANT, JSON.writeValueAsString(Map.of(
                        "reply", "Cái này mình chịu, mình chỉ giúp bạn chọn món thôi. Bạn đang thèm gì không?", "dishIds", List.of()))));
    }

    private static String vnd(int amount) {
        return "%,dđ".formatted(amount).replace(',', '.');
    }

    private static BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE", "Trợ lý đang bận, bạn thử lại sau nhé.");
    }
}
