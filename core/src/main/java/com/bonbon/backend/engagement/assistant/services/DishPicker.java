package com.bonbon.backend.engagement.assistant.services;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.bonbon.backend.commerce.order.services.AssistantLookups.Dish;
import com.bonbon.backend.shared.ai.ChatModel;
import com.bonbon.backend.shared.ai.ChatModelUnavailableException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Picks dishes for "Hỏi AI". Most questions name a dish or a budget, and those are answered at once by matching words (no accents)
 * against the dishes nearby; only a vague wish ("món gì nóng hổi", "rẻ hơn chút") goes to the language model, which is shown at
 * most 20 dishes under short codes and answers with codes. A code it made up is dropped, so every dish returned can be ordered.
 * The demo box runs the model on CPU and reads about 12 tokens a second, so its prompt is kept near a thousand tokens.
 */
@Component
class DishPicker {

    static final int MAX_PICKS = 4;
    private static final int MAX_DISHES = 20;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern CODE = Pattern.compile("\\s*[(\\[]?\\b[dD]\\d+\\b[)\\]]?:?");
    /** Small multilingual models slip into Chinese now and then; those runs of text are dropped. */
    private static final Pattern CJK = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]+");
    private static final Pattern BUDGET = Pattern.compile("(\\d+)\\s*(k|nghin|ngan|dong|vnd|d)?(?![a-z0-9])");
    /** Words that say nothing about which dish: asking, eating, people, time of day, money. */
    static final Set<String> FILLER = Set.of("an", "gi", "mon", "cho", "toi", "minh", "nay", "trua", "sang", "chieu", "duoi", "tam",
            "nguoi", "muon", "nao", "co", "khong", "di", "nhe", "nha", "mot", "va", "la", "voi", "it", "nhieu", "goi", "y", "ban", "do",
            "thi", "de", "hom", "dang", "them", "can", "duoc", "ma", "hay", "hoac", "tren", "khoang", "re", "ngon", "quan", "uong",
            "bua", "nen", "dat", "oi", "em", "anh", "chi", "nghin", "ngan", "dong", "vnd", "tien", "gia", "tro", "lai", "xiu", "chut",
            "luon", "nua", "ok", "vay", "the", "sao", "ne", "dem", "khuya", "giup", "tim", "xem", "nhat", "hon", "gium", "dum", "may", "bang", "bao");
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "reply", Map.of("type", "string"),
                    "dishIds", Map.of("type", "array", "items", Map.of("type", "string"))),
            "required", List.of("reply", "dishIds"));
    /** The same for every customer, so the model server can keep it read between questions. */
    private static final String RULES = """
            Bạn là trợ lý chọn món của app đặt đồ ăn. Chọn 1 đến 4 món hợp nhất trong DANH SÁCH MÓN cho khách. Quy tắc:
            - Chỉ chọn món trong danh sách, không bịa món, quán hay giá. Để ý ngân sách, khẩu vị, số người.
            - Viết tiếng Việt có dấu, thân thiện, tối đa 2 câu, gọi món bằng tên, không viết mã món. Ghi mã món đã chọn vào dishIds.

            DANH SÁCH MÓN (mã | món | giá | quán):
            """;

    private final ChatModel model;

    DishPicker(ChatModel model) {
        this.model = model;
    }

    record Picked(String reply, List<Dish> dishes) {
    }

    /** The customer's words that could name a dish: folded, without the filler. */
    static Set<String> dishWords(String text) {
        Set<String> words = new LinkedHashSet<>(Folding.words(text));
        // "tầm" (about) folds like "tấm": kept in "cơm tấm"
        boolean comTam = Folding.padded(text).contains(" com tam ");
        words.removeIf(w -> w.length() < 2 || (FILLER.contains(w) && !(comTam && w.equals("tam"))) || w.chars().anyMatch(Character::isDigit));
        return words;
    }

    /** How many of {@code words} are in the dish's or its shop's name. */
    static int matches(Dish dish, Set<String> words) {
        Set<String> name = new HashSet<>(Folding.words(dish.dish().name() + " " + dish.shop().name()));
        return (int) words.stream().filter(name::contains).count();
    }

    /** Words in the dish's own name count double those only in its shop's name: "bún bò" is "Bún bò thường", not "Chả cua thêm" at a bún bò shop. */
    static int score(Dish dish, Set<String> words) {
        Set<String> name = new HashSet<>(Folding.words(dish.dish().name()));
        return matches(dish, words) + (int) words.stream().filter(name::contains).count();
    }

    /** The highest price the customer named ("dưới 50k", "50.000đ", "50 nghìn"), in đồng; null when none. */
    static Integer budget(String text) {
        Integer best = null;
        Matcher m = BUDGET.matcher(String.join(" ", Folding.words(text.replaceAll("(\\d)[.,](\\d{3})", "$1$2"))));
        while (m.find()) {
            int value = Integer.parseInt(m.group(1));
            boolean thousands = m.group(2) != null && m.group(2).matches("k|nghin|ngan");
            int amount = thousands && value < 1000 ? value * 1000 : value;   // "50k", "50 nghìn"; a bare "3" is a head count
            if (amount >= 5_000) {
                best = best == null ? amount : Math.max(best, amount);
            }
        }
        return best;
    }

    /**
     * An answer without the model, or null when the question needs it: the dishes the question names (at least half its words match the
     * dish or shop name; within the budget first),
     * or, when it names none, the dishes within the budget, or the home page's first dishes from different shops.
     */
    Picked byRules(String question, List<Dish> menu) {
        Set<String> words = dishWords(question);
        Integer budget = budget(question);
        if (!words.isEmpty()) {
            // a dish has to match at least half the words, or "món nước nóng hổi" would answer with "Nước cam"
            List<Dish> named = menu.stream().filter(d -> matches(d, words) * 2 >= words.size())
                    .sorted(Comparator.comparingInt((Dish d) -> -score(d, words)).thenComparingInt(d -> over(d, budget))).toList();
            if (named.isEmpty()) {
                return null;
            }
            // the closest matches only ("bún bò" is not "bò bía"), within the budget when some are; weaker ones only to make two
            int best = score(named.getFirst(), words);
            List<Dish> closest = named.stream().filter(d -> score(d, words) == best).toList();
            List<Dish> affordable = closest.stream().filter(d -> over(d, budget) == 0).toList();
            List<Dish> picks = new ArrayList<>(varied(affordable.isEmpty() ? closest : affordable));
            for (Dish d : named) {
                if (picks.size() < 2 && !picks.contains(d) && over(d, budget) == 0) {
                    picks.add(d);
                }
            }
            boolean fits = budget == null || picks.stream().allMatch(d -> d.dish().price() <= budget);
            return new Picked((fits ? "Có mấy món hợp ý bạn nè: " : "Mình tìm được mấy món này, có món hơi quá ngân sách: ") + names(picks) + ".", picks);
        }
        if (budget != null) {
            List<Dish> within = menu.stream().filter(d -> d.dish().price() <= budget).toList();
            if (within.isEmpty()) {
                List<Dish> cheapest = varied(menu.stream().sorted(Comparator.comparingInt(d -> d.dish().price())).toList());
                return new Picked("Quanh bạn chưa có món nào trong tầm " + price(budget) + ". Rẻ nhất là " + names(cheapest) + ".", cheapest);
            }
            List<Dish> picks = varied(within);
            return new Picked("Trong tầm " + price(budget) + " bạn thử " + names(picks) + " nhé.", picks);
        }
        return popular(menu);
    }

    /** The home page's first dishes, from different shops: what is said when nothing narrows the choice, or the model cannot answer. */
    Picked popular(List<Dish> menu) {
        List<Dish> picks = varied(menu);
        return new Picked("Mấy món đang được chuộng quanh bạn: " + names(picks) + ". Bạn thích món nước, cơm hay ăn vặt để mình chọn sát hơn?", picks);
    }

    /** The model's pick among the dishes most related to the whole conversation; throws when the model is off, busy or slow. */
    Picked byModel(List<ChatModel.Message> conversation, List<Dish> menu) {
        Map<String, Dish> codes = new LinkedHashMap<>();
        menu.stream().limit(MAX_DISHES).forEach(d -> codes.put("d" + (codes.size() + 1), d));
        StringBuilder system = new StringBuilder(RULES);
        codes.forEach((code, d) -> system.append(code).append(" | ").append(d.dish().name()).append(" | ").append(price(d.dish().price()))
                .append(" | ").append(d.shop().name()).append('\n'));
        List<ChatModel.Message> messages = new ArrayList<>();
        messages.add(new ChatModel.Message(ChatModel.Role.SYSTEM, system.toString()));
        messages.addAll(conversation);
        JsonNode answer;
        try {
            answer = JSON.readTree(model.answer(messages, SCHEMA, 120));
        } catch (JacksonException e) {
            throw new ChatModelUnavailableException();
        }
        Set<String> picked = new LinkedHashSet<>();
        answer.path("dishIds").forEach(id -> picked.add(id.asString("").strip().toLowerCase()));
        List<Dish> picks = picked.stream().map(codes::get).filter(d -> d != null).limit(MAX_PICKS).toList();
        String reply = clean(answer.path("reply").asString(""));
        return picks.isEmpty() || reply.isEmpty() ? null : new Picked(reply, picks);
    }

    /** The dishes to show the model: those sharing a word with what the customer said first, then within budget, in home page order. */
    static List<Dish> relevant(List<Dish> menu, String said) {
        Set<String> words = dishWords(said);
        Integer budget = budget(said);
        return menu.stream().sorted(Comparator.comparingInt((Dish d) -> -score(d, words)).thenComparingInt(d -> over(d, budget)))
                .limit(MAX_DISHES).toList();
    }

    /** Dish codes and stray Chinese taken out of what the model wrote. */
    static String clean(String reply) {
        return CJK.matcher(CODE.matcher(reply).replaceAll("")).replaceAll("").replaceAll("\\s+([,.!?])", "$1").replaceAll("\\s{2,}", " ").strip();
    }

    private static int over(Dish d, Integer budget) {
        return budget != null && d.dish().price() > budget ? 1 : 0;
    }

    /** Up to four dishes, from different shops first. */
    private static List<Dish> varied(List<Dish> ranked) {
        List<Dish> picks = new ArrayList<>();
        Set<Object> shops = new HashSet<>();
        for (Dish d : ranked) {
            if (picks.size() < MAX_PICKS && shops.add(d.shop().id())) {
                picks.add(d);
            }
        }
        for (Dish d : ranked) {
            if (picks.size() < MAX_PICKS && !picks.contains(d)) {
                picks.add(d);
            }
        }
        return picks;
    }

    private static String names(List<Dish> dishes) {
        return String.join(", ", dishes.stream().map(d -> d.dish().name() + " (" + price(d.dish().price()) + ", " + d.shop().name() + ")").toList());
    }

    /** "45k", or "45.500đ" when it is not a round thousand. */
    static String price(int amount) {
        return amount % 1000 == 0 ? (amount / 1000) + "k" : "%,dđ".formatted(amount).replace(',', '.');
    }
}
