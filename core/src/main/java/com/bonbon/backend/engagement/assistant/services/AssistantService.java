package com.bonbon.backend.engagement.assistant.services;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.bonbon.backend.commerce.order.models.OrderStatus;
import com.bonbon.backend.commerce.order.services.AssistantLookups;
import com.bonbon.backend.commerce.order.services.AssistantLookups.Dish;
import com.bonbon.backend.engagement.support.services.HelpChatService;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService.Shop;
import com.bonbon.backend.shared.ai.ChatModel;
import com.bonbon.backend.shared.ai.ChatModelUnavailableException;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Hỏi AI" (owner 2026-12-09): answers fast first. A question is read by rules on its folded words and answered, without the language
 * model, from what the platform knows: an answer an administrator saved for it, greetings and thanks, what the assistant can do, what
 * the customer asked before, their latest order, the shops around them, a help-centre article, or the dishes it names or the budget it
 * gives. Only a vague wish or a question the rules cannot place goes to the model, and its answer is kept for half an hour for the same
 * question; when the model is slow, busy or off a rule answers instead, so the customer is never left waiting on an error. Every
 * question is logged with what it was about and where the answer came from (no customer id), for the administrators.
 */
@Service
public class AssistantService {

    static final int MAX_TURNS = 12;
    static final int MAX_CHARS = 500;
    private static final int PER_MINUTE = 20;
    private static final int PER_HOUR = 200;
    private static final int MODEL_PER_MINUTE = 6;
    private static final int MODEL_PER_HOUR = 40;
    private static final String AUDIENCE = "CUSTOMER";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, Object> CHAT_SCHEMA = Map.of(
            "type", "object", "properties", Map.of("reply", Map.of("type", "string")), "required", List.of("reply"));
    private static final String CHAT_RULES = """
            Bạn là trợ lý "Hỏi AI" của bonbon, app đặt đồ ăn từ các quán trong khu dân cư, giao nội khu. Bạn chỉ nói về: chọn món, \
            các quán quanh khách, đơn hàng của khách và cách dùng app. Trả lời tiếng Việt có dấu, thân thiện, tối đa 2 câu ngắn. \
            Không bịa giá, chính sách hay số liệu; chưa chắc thì mời khách xem Trung tâm trợ giúp. Câu ngoài phạm vi đó thì nói nhẹ nhàng \
            là bạn chỉ giúp được chuyện đặt món.""";
    private static final Set<String> GENERIC_SHOP_WORDS = Set.of("quan", "tiem", "nha", "hang", "shop", "store", "cua", "the");

    static final String GREETING = "Chào bạn! Mình là trợ lý của bonbon. Bạn đang thèm gì, ăn mấy người, tầm bao nhiêu tiền? Bạn cũng có thể hỏi về quán, đơn hàng hay cách dùng app.";
    static final String THANKS = "Không có gì nè! Cần chọn món nữa thì cứ hỏi mình nhé.";
    static final String GOODBYE = "Tạm biệt bạn, chúc bạn ăn ngon!";
    static final String ABOUT = "Mình là trợ lý Hỏi AI của bonbon. Mình giúp bạn chọn món theo khẩu vị, số người, ngân sách; xem thông tin các quán quanh bạn "
            + "(giờ mở cửa, phí giao, đơn tối thiểu, đánh giá); xem đơn gần nhất của bạn; và chỉ cách dùng app như đặt, huỷ đơn, thanh toán, hoàn tiền.";
    static final String OUT_OF_AREA = "Chưa có quán nào giao tới địa chỉ của bạn, nên mình chưa gợi ý được. Bạn thử chọn địa chỉ giao khác nhé.";
    static final String ALL_CLOSED = "Các quán giao tới chỗ bạn đang đóng cửa hết rồi. Bạn quay lại vào giờ mở bán nhé.";
    static final String NOT_SURE = "Câu này mình chưa trả lời được. Mình giúp được: chọn món, thông tin quán quanh bạn, đơn của bạn và cách dùng app. "
            + "Bạn cũng có thể xem Trung tâm trợ giúp nhé.";

    private final AssistantLookups lookups;
    private final ShopCatalogService catalog;
    private final HelpChatService help;
    private final DishPicker picker;
    private final ChatModel model;
    private final AnswerCache cache;
    private final AssistantRecordsService records;
    private final RateLimiter rateLimiter;

    AssistantService(AssistantLookups lookups, ShopCatalogService catalog, HelpChatService help, DishPicker picker, ChatModel model,
            AnswerCache cache, AssistantRecordsService records, RateLimiter rateLimiter) {
        this.lookups = lookups;
        this.catalog = catalog;
        this.help = help;
        this.picker = picker;
        this.model = model;
        this.cache = cache;
        this.records = records;
        this.rateLimiter = rateLimiter;
    }

    /** One line of the conversation so far; the app keeps it, the server keeps nothing but the question. */
    public record Turn(boolean fromCustomer, String text) {
    }

    public enum LinkKind { SHOP, ORDER, HELP_ARTICLE }

    /** Where the answer points: a shop, one of the customer's orders, or a help-centre article. */
    public record Link(LinkKind kind, UUID id, String label) {
    }

    /** {@code outOfArea}: no shop delivers to the point, so nothing was suggested. */
    public record Answer(String reply, List<Dish> dishes, boolean outOfArea, AssistantIntent intent, AssistantSource source, Link link) {

        static Answer rule(AssistantIntent intent, String reply) {
            return new Answer(reply, List.of(), false, intent, AssistantSource.RULE, null);
        }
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
        long started = System.nanoTime();
        String question = turns.getLast().text().strip();
        Answer answer = route(customerId, question, turns, lat, lng, now);
        records.log(question, answer.intent(), answer.source(), (System.nanoTime() - started) / 1_000_000, answer.dishes().size());
        return answer;
    }

    private Answer route(UUID customerId, String question, List<Turn> turns, double lat, double lng, Instant now) {
        String padded = Folding.padded(question);
        GuardRules.Concern concern = GuardRules.concern(padded);
        if (concern != null) {
            return Answer.rule(concern == GuardRules.Concern.OFF_TOPIC ? AssistantIntent.OFF_TOPIC : AssistantIntent.SENSITIVE, concern.reply);
        }
        Optional<String> saved = records.savedAnswer(question);
        if (saved.isPresent()) {
            return new Answer(saved.get(), List.of(), false, roughIntent(question, padded), AssistantSource.SAVED, null);
        }
        AssistantIntent courtesy = IntentRules.courtesy(question);
        if (courtesy != null) {
            return Answer.rule(courtesy, switch (courtesy) {
                case THANKS -> THANKS;
                case GOODBYE -> GOODBYE;
                default -> GREETING;
            });
        }
        if (IntentRules.about(padded)) {
            return Answer.rule(AssistantIntent.ABOUT, ABOUT);
        }
        if (IntentRules.history(padded)) {
            return Answer.rule(AssistantIntent.HISTORY, history(turns));
        }
        if (IntentRules.myOrder(padded)) {
            return myOrder(customerId);
        }

        AssistantLookups.Nearby nearby = lookups.nearby(customerId, lat, lng, now);
        boolean food = IntentRules.food(padded) || DishPicker.budget(question) != null;
        Shop named = namedShop(nearby.shops(), padded);
        if (IntentRules.size(padded)) {
            return nearby.outOfArea() ? outOfArea(AssistantIntent.DISH_SIZE) : dishSize(question, nearby, named, lat, lng);
        }
        if (named != null && (IntentRules.shopFacts(padded) || !food)) {
            return shopInfo(named, padded);
        }
        Optional<HelpChatService.Match> article = help.bestArticle(question, AUDIENCE);
        if (article.isPresent() && (!food || article.get().score() >= 2 * 10)) {
            return helpAnswer(article.get());
        }
        if (IntentRules.shopFacts(padded) || (IntentRules.aboutShops(padded) && !food)) {
            return nearby.outOfArea() ? outOfArea(AssistantIntent.SHOP_INFO) : shopsOverview(nearby.shops(), padded);
        }
        boolean namesDish = !DishPicker.dishWords(question).isEmpty() && picker.byRules(question, nearby.dishes()) != null;
        if (food || named != null || namesDish) {
            return dishes(customerId, question, turns, nearby, now);
        }
        return chat(customerId, question, turns, now);
    }

    /** Words that ask about size rather than name the dish. */
    private static final Set<String> SIZE_WORDS = Set.of("size", "kich", "thuoc", "co", "lon", "nho", "vua", "to", "inch", "ml", "lit",
            "gram", "gam", "kg", "dinh", "luong", "khoi", "phan", "suat", "ly", "coc", "hop", "du", "no", "mieng", "cai", "cuon", "xien", "s", "m",
            "l", "xl", "hay");

    /**
     * "Trà sữa có size L không", "pizza mấy inch": the dish the question names, looked up in full in its shop's menu (the named shop's,
     * else the shops whose home-page dishes match, else every shop around), answered with its size options and what its description
     * says. The model is never asked: a size it made up could be ordered by mistake.
     */
    private Answer dishSize(String question, AssistantLookups.Nearby nearby, Shop named, double lat, double lng) {
        Set<String> words = DishPicker.dishWords(question);
        words.removeAll(SIZE_WORDS);
        if (words.isEmpty()) {
            return Answer.rule(AssistantIntent.DISH_SIZE, "Bạn hỏi kích thước món nào? Gõ cả tên món, ví dụ \"trà sữa có size L không\" "
                    + "hay \"pizza bao nhiêu inch\" nhé.");
        }
        List<Shop> shops;
        if (named != null) {
            shops = List.of(named);
        } else {
            // shops whose home-page dishes look like it first, then the rest (a dish need not be among a shop's first five)
            List<Shop> likely = nearby.dishes().stream().filter(d -> DishPicker.matches(d, words) > 0).map(Dish::shop).distinct().toList();
            Set<UUID> seen = likely.stream().map(Shop::id).collect(Collectors.toSet());
            shops = new ArrayList<>(likely);
            nearby.shops().stream().filter(shop -> !seen.contains(shop.id())).forEach(shops::add);
        }
        // every word must be in the dish's name ("cơm tấm" is not "cơm gà"); the name holding them in order and dishes with sizes first
        String phrase = " " + String.join(" ", words) + " ";
        record Found(ShopCatalogService.Item item, Shop shop, boolean inOrder, boolean sized) {
        }
        List<Found> found = new ArrayList<>();
        for (Shop shop : shops.stream().limit(20).toList()) {
            catalog.menu(shop.id(), lat, lng).ifPresent(menu -> menu.sections().stream().flatMap(section -> section.items().stream())
                    .filter(item -> Folding.words(item.name()).containsAll(words))
                    .forEach(item -> found.add(new Found(item, shop, Folding.padded(item.name()).contains(phrase),
                            item.optionGroups().stream().anyMatch(AssistantService::looksLikeSize)))));
        }
        if (found.isEmpty()) {
            return Answer.rule(AssistantIntent.DISH_SIZE, "Mình chưa thấy món này ở các quán quanh bạn. Bạn gõ đúng tên món như trên thực đơn "
                    + "giúp mình nhé.");
        }
        List<Found> picks = found.stream().sorted(Comparator.comparing((Found f) -> !f.inOrder()).thenComparing(f -> !f.sized())).limit(3).toList();
        String reply = picks.size() == 1 ? sizeOf(picks.getFirst().item(), picks.getFirst().shop(), true)
                : picks.stream().map(f -> sizeOf(f.item(), f.shop(), false)).collect(Collectors.joining(" "));
        Shop first = picks.getFirst().shop();
        return new Answer(reply, List.of(), false, AssistantIntent.DISH_SIZE, AssistantSource.RULE,
                new Link(LinkKind.SHOP, first.id(), "Xem " + first.name()));
    }

    /** One dish's sizes, or what its description says, or that the shop did not say; {@code alone} adds the description and a hint. */
    private static String sizeOf(ShopCatalogService.Item item, Shop shop, boolean alone) {
        String dish = "%s (%s, %s)".formatted(item.name(), shop.name(), DishPicker.price(item.price()));
        List<String> sizes = item.optionGroups().stream().filter(AssistantService::looksLikeSize).map(g -> g.name() + ": "
                + g.options().stream().filter(ShopCatalogService.MenuOption::available)
                        .map(o -> o.priceDelta() > 0 ? o.name() + " (+" + DishPicker.price(o.priceDelta()) + ")" : o.name())
                        .collect(Collectors.joining(", "))).toList();
        String description = item.description() == null ? "" : item.description().strip();
        if (!sizes.isEmpty()) {
            return dish + " có " + String.join("; ", sizes) + "." + (alone && !description.isEmpty() ? " Mô tả: " + clip(description, 140) : "");
        }
        if (!description.isEmpty()) {
            return dish + " chỉ có một cỡ" + (alone ? ", quán ghi: " + clip(description, 160) : ".");
        }
        return dish + " chỉ có một cỡ, quán chưa ghi định lượng." + (alone ? " Bạn nhắn tin cho quán trong app để hỏi rõ nhé." : "");
    }

    private static final List<String> SIZE_GROUP = List.of("size", "co", "kich co", "kich thuoc", "loai", "phan", "ly", "coc", "dinh luong");
    private static final Set<String> SIZE_OPTION = Set.of("s", "m", "l", "xl", "lon", "nho", "vua", "to", "inch", "ml", "nguoi");

    /** An option group about size: named so ("Size", "Cỡ", "Phần"), or its options are ("M", "L", "Lớn", "9 inch"). */
    private static boolean looksLikeSize(ShopCatalogService.MenuOptionGroup group) {
        return Folding.hasAny(Folding.padded(group.name()), SIZE_GROUP) || (!group.options().isEmpty() && group.options().stream()
                .allMatch(o -> Folding.words(o.name()).stream().anyMatch(SIZE_OPTION::contains)));
    }

    /** What a saved answer was about, for the log: the same rules without the data. */
    private static AssistantIntent roughIntent(String question, String padded) {
        AssistantIntent courtesy = IntentRules.courtesy(question);
        if (courtesy != null) {
            return courtesy;
        }
        if (IntentRules.about(padded)) {
            return AssistantIntent.ABOUT;
        }
        if (IntentRules.myOrder(padded)) {
            return AssistantIntent.MY_ORDER;
        }
        if (IntentRules.shopFacts(padded)) {
            return AssistantIntent.SHOP_INFO;
        }
        return IntentRules.food(padded) ? AssistantIntent.DISH : AssistantIntent.OTHER;
    }

    private static String history(List<Turn> turns) {
        List<String> asked = turns.subList(0, turns.size() - 1).stream().filter(Turn::fromCustomer).map(t -> clip(t.text().strip(), 80)).toList();
        if (asked.isEmpty()) {
            return "Đây là câu đầu tiên bạn hỏi mình đó. Bạn muốn ăn gì nè?";
        }
        List<String> last = asked.subList(Math.max(0, asked.size() - 3), asked.size());
        return (asked.size() > 3 ? "Mấy câu gần nhất bạn hỏi: " : "Bạn đã hỏi: ")
                + last.stream().map(q -> "“" + q + "”").collect(Collectors.joining(", ")) + ".";
    }

    private Answer myOrder(UUID customerId) {
        var latest = lookups.latestOrder(customerId);
        if (latest.isEmpty()) {
            return Answer.rule(AssistantIntent.MY_ORDER, "Bạn chưa có đơn nào. Muốn mình gợi ý món cho đơn đầu tiên không?");
        }
        var o = latest.get();
        String reply = "Đơn #%d ở %s (%s) %s.".formatted(o.number(), o.shopName(), DishPicker.price(o.grandTotal()), status(o.status()));
        if (o.open() > 1) {
            reply += " Bạn đang có %d đơn chưa xong, xem hết ở mục Đơn hàng nhé.".formatted(o.open());
        }
        return new Answer(reply, List.of(), false, AssistantIntent.MY_ORDER, AssistantSource.RULE,
                new Link(LinkKind.ORDER, o.id(), "Xem đơn #" + o.number()));
    }

    private static String status(OrderStatus status) {
        return switch (status) {
            case PENDING_PAYMENT -> "đang chờ bạn thanh toán";
            case PLACED -> "đang chờ quán xác nhận";
            case CONFIRMED -> "đã được quán nhận";
            case PREPARING -> "đang được quán chuẩn bị";
            case OUT_FOR_DELIVERY -> "đang trên đường giao tới bạn";
            case DELIVERED -> "đã giao xong";
            case REJECTED -> "bị quán từ chối";
            case CANCELLED -> "đã huỷ";
            case NOT_DELIVERED -> "không giao được";
        };
    }

    /** The nearby shop whose name (without "quán", "tiệm"...) the question contains as whole words; the longest name wins. */
    private static Shop namedShop(List<Shop> shops, String padded) {
        Shop best = null;
        int bestLength = 0;
        for (Shop shop : shops) {
            List<String> words = Folding.words(shop.name()).stream().filter(w -> !GENERIC_SHOP_WORDS.contains(w)).toList();
            String phrase = String.join(" ", words);
            if (phrase.length() >= 3 && padded.contains(" " + phrase + " ") && phrase.length() > bestLength) {
                best = shop;
                bestLength = phrase.length();
            }
        }
        return best;
    }

    private Answer shopInfo(Shop shop, String padded) {
        List<String> facts = new ArrayList<>();
        boolean hours = Folding.hasAny(padded, IntentRules.SHOP_HOURS);
        boolean fee = Folding.hasAny(padded, IntentRules.SHOP_FEE);
        boolean minimum = Folding.hasAny(padded, IntentRules.SHOP_MINIMUM);
        boolean rating = Folding.hasAny(padded, IntentRules.SHOP_RATING);
        boolean distance = Folding.hasAny(padded, IntentRules.SHOP_DISTANCE);
        boolean deals = Folding.hasAny(padded, IntentRules.SHOP_DEALS);
        boolean all = !(hours || fee || minimum || rating || distance || deals);
        if (hours || all) {
            facts.add(hours(shop));
        }
        if (distance || all) {
            facts.add(shop.distanceKm() == null ? "chưa rõ khoảng cách" : "cách bạn %.1f km".formatted(shop.distanceKm()).replace('.', ','));
        }
        if (fee || all) {
            facts.add(fee(shop));
        }
        if (minimum || all) {
            facts.add(shop.minOrderValue() == null || shop.minOrderValue() == 0 ? "không có đơn tối thiểu" : "đơn tối thiểu " + DishPicker.price(shop.minOrderValue()));
        }
        if (rating || all) {
            facts.add(rating(shop));
        }
        if (deals) {
            facts.add("mã giảm giá của quán bạn xem ở trang quán nhé");
        }
        return new Answer(shop.name() + ": " + String.join(", ", facts) + ".", List.of(), false, AssistantIntent.SHOP_INFO, AssistantSource.RULE,
                new Link(LinkKind.SHOP, shop.id(), "Xem quán"));
    }

    private String hours(Shop shop) {
        var schedule = catalog.schedule(shop.id());
        if (schedule.isEmpty()) {
            return shop.open() ? "đang mở cửa" : "đang đóng cửa";
        }
        var s = schedule.get();
        if (s.open()) {
            return s.closesAt() == null ? "đang mở cửa" : "đang mở cửa, đóng lúc " + s.closesAt();
        }
        return s.opensAt() == null ? "đang đóng cửa" : "đang đóng cửa, mở lại lúc " + s.opensAt() + (s.opensDay() == null ? "" : " " + weekday(s.opensDay()));
    }

    private static String weekday(int day) {
        return day == 7 ? "Chủ nhật" : "thứ " + (day + 1);
    }

    private static String fee(Shop shop) {
        if (shop.deliveryFee() == null || shop.deliveryFee() == 0) {
            return "miễn phí giao";
        }
        String text = "phí giao " + DishPicker.price(shop.deliveryFee());
        return shop.freeDeliveryThreshold() == null ? text : text + " (miễn phí cho đơn từ " + DishPicker.price(shop.freeDeliveryThreshold()) + ")";
    }

    private static String rating(Shop shop) {
        return shop.ratingCount() > 0 && shop.ratingAverage() != null
                ? "%.1f sao (%d đánh giá)".formatted(shop.ratingAverage(), shop.ratingCount()).replace('.', ',')
                : "chưa có đánh giá";
    }

    /** About the shops around the customer in general: the nearest, best rated, cheapest to deliver, or how many are open. */
    private static Answer shopsOverview(List<Shop> shops, String padded) {
        List<Shop> open = shops.stream().filter(Shop::open).toList();
        if (open.isEmpty()) {
            return Answer.rule(AssistantIntent.SHOP_INFO, ALL_CLOSED);
        }
        Function<List<Shop>, Link> first = list -> new Link(LinkKind.SHOP, list.getFirst().id(), "Xem " + list.getFirst().name());
        List<Shop> picks;
        String reply;
        if (Folding.hasAny(padded, IntentRules.SHOP_RATING)) {
            picks = open.stream().filter(s -> s.ratingCount() > 0 && s.ratingAverage() != null)
                    .sorted(Comparator.comparing(Shop::ratingAverage).reversed().thenComparing(Shop::ratingCount, Comparator.reverseOrder())).limit(3).toList();
            reply = picks.isEmpty() ? "Các quán quanh bạn chưa có đánh giá nào."
                    : "Quán được đánh giá cao quanh bạn: " + picks.stream().map(s -> s.name() + " (" + rating(s) + ")").collect(Collectors.joining(", ")) + ".";
        } else if (Folding.hasAny(padded, IntentRules.SHOP_FEE)) {
            picks = open.stream().sorted(Comparator.comparing((Shop s) -> s.deliveryFee() == null ? 0 : s.deliveryFee())).limit(3).toList();
            reply = "Phí giao thấp nhất quanh bạn: " + picks.stream().map(s -> s.name() + " (" + fee(s) + ")").collect(Collectors.joining(", ")) + ".";
        } else if (Folding.hasAny(padded, IntentRules.SHOP_HOURS)) {
            picks = open.stream().limit(3).toList();
            reply = "Quanh bạn có %d/%d quán đang mở, ví dụ %s.".formatted(open.size(), shops.size(),
                    picks.stream().map(Shop::name).collect(Collectors.joining(", ")));
        } else {
            picks = open.stream().filter(s -> s.distanceKm() != null).sorted(Comparator.comparing(Shop::distanceKm)).limit(3).toList();
            if (picks.isEmpty()) {
                picks = open.stream().limit(3).toList();
            }
            reply = "Quanh bạn có %d quán đang mở. Gần nhất: %s.".formatted(open.size(), picks.stream()
                    .map(s -> s.distanceKm() == null ? s.name() : s.name() + " (" + "%.1f km".formatted(s.distanceKm()).replace('.', ',') + ")")
                    .collect(Collectors.joining(", ")));
        }
        return new Answer(reply, List.of(), false, AssistantIntent.SHOP_INFO, AssistantSource.RULE, picks.isEmpty() ? null : first.apply(picks));
    }

    private static Answer helpAnswer(HelpChatService.Match article) {
        String body = article.body().replaceAll("!?\\[([^\\]]*)]\\([^)]*\\)", "$1").replaceAll("[#*_`>|]+", " ").replaceAll("\\s+", " ").strip();
        return new Answer(article.title() + ": " + excerpt(body, 280), List.of(), false, AssistantIntent.APP_HELP, AssistantSource.RULE,
                new Link(LinkKind.HELP_ARTICLE, article.id(), "Đọc hướng dẫn"));
    }

    /** At most {@code max} characters, cut after a sentence when there is one, else at a word with "…". */
    private static String excerpt(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        String head = text.substring(0, max);
        int end = Math.max(head.lastIndexOf(". "), Math.max(head.lastIndexOf("! "), head.lastIndexOf("? ")));
        if (end > max / 3) {
            return head.substring(0, end + 1);
        }
        int space = head.lastIndexOf(' ');
        return (space > 0 ? head.substring(0, space) : head) + "…";
    }

    private static Answer outOfArea(AssistantIntent intent) {
        return new Answer(OUT_OF_AREA, List.of(), true, intent, AssistantSource.RULE, null);
    }

    private Answer dishes(UUID customerId, String question, List<Turn> turns, AssistantLookups.Nearby nearby, Instant now) {
        if (nearby.outOfArea()) {
            return outOfArea(AssistantIntent.DISH);
        }
        if (nearby.dishes().isEmpty()) {
            return Answer.rule(AssistantIntent.DISH, ALL_CLOSED);
        }
        // "rẻ hơn chút", "món khác đi": a follow-up that names nothing needs the conversation, so the model
        boolean followUp = turns.size() > 1 && DishPicker.dishWords(question).isEmpty() && DishPicker.budget(question) == null
                && !Folding.hasAny(Folding.padded(question), List.of("an gi", "uong gi", "goi y"));
        if (!followUp) {
            DishPicker.Picked byRules = picker.byRules(question, nearby.dishes());
            if (byRules != null) {
                return picked(byRules, AssistantSource.RULE);
            }
        }
        String said = turns.stream().filter(Turn::fromCustomer).map(Turn::text).collect(Collectors.joining(" "));
        List<Dish> menu = DishPicker.relevant(nearby.dishes(), said);
        String key = "DISH|" + Folding.key(said) + "|" + menu.stream().map(d -> d.dish().id().toString()).collect(Collectors.joining(",")).hashCode();
        var hit = cache.get(key, now);
        if (hit.isPresent()) {
            Map<UUID, Dish> byId = menu.stream().collect(Collectors.toMap(d -> d.dish().id(), d -> d, (a, b) -> a));
            List<Dish> again = hit.get().dishIds().stream().map(byId::get).filter(Objects::nonNull).toList();
            if (!again.isEmpty()) {
                return picked(new DishPicker.Picked(hit.get().reply(), again), AssistantSource.CACHE);
            }
        }
        if (modelAllowed(customerId)) {
            try {
                DishPicker.Picked byModel = picker.byModel(conversation(turns), menu);
                if (byModel != null) {
                    cache.put(key, byModel.reply(), byModel.dishes().stream().map(d -> d.dish().id()).toList(), now);
                    return picked(byModel, AssistantSource.MODEL);
                }
            } catch (ChatModelUnavailableException e) {
                // a rule answers instead
            }
        }
        return picked(picker.popular(menu), AssistantSource.FALLBACK);
    }

    private static Answer picked(DishPicker.Picked picked, AssistantSource source) {
        return new Answer(picked.reply(), picked.dishes(), false, AssistantIntent.DISH, source, null);
    }

    /** A question the rules cannot place: the model answers in two sentences, inside the assistant's scope. */
    private Answer chat(UUID customerId, String question, List<Turn> turns, Instant now) {
        boolean alone = turns.stream().filter(Turn::fromCustomer).count() == 1;
        String key = "OTHER|" + Folding.key(question);
        if (alone) {
            var hit = cache.get(key, now);
            if (hit.isPresent()) {
                return new Answer(hit.get().reply(), List.of(), false, AssistantIntent.OTHER, AssistantSource.CACHE, null);
            }
        }
        if (modelAllowed(customerId)) {
            try {
                List<ChatModel.Message> messages = new ArrayList<>();
                messages.add(new ChatModel.Message(ChatModel.Role.SYSTEM, CHAT_RULES));
                List<ChatModel.Message> recent = conversation(turns);
                messages.addAll(recent.subList(Math.max(0, recent.size() - 6), recent.size()));
                String reply = DishPicker.clean(JSON.readTree(model.answer(messages, CHAT_SCHEMA, 80)).path("reply").asString(""));
                if (!reply.isEmpty()) {
                    if (alone) {
                        cache.put(key, reply, List.of(), now);
                    }
                    return new Answer(reply, List.of(), false, AssistantIntent.OTHER, AssistantSource.MODEL, null);
                }
            } catch (ChatModelUnavailableException | JacksonException e) {
                // a rule answers instead
            }
        }
        return new Answer(NOT_SURE, List.of(), false, AssistantIntent.OTHER, AssistantSource.FALLBACK, null);
    }

    private boolean modelAllowed(UUID customerId) {
        return rateLimiter.tryAcquire("assistant-model:minute:" + customerId, MODEL_PER_MINUTE, Duration.ofMinutes(1))
                && rateLimiter.tryAcquire("assistant-model:hour:" + customerId, MODEL_PER_HOUR, Duration.ofHours(1));
    }

    private static List<ChatModel.Message> conversation(List<Turn> turns) {
        return turns.stream().map(t -> new ChatModel.Message(t.fromCustomer() ? ChatModel.Role.USER : ChatModel.Role.ASSISTANT, t.text().strip())).toList();
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
