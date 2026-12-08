package com.bonbon.backend.engagement.assistant.services;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * The phrases that tell what a question is about, compared on folded text (no accents, whole words). Only what does not need data
 * is decided here; whether the question names a nearby shop, a dish or a help article is checked by {@link AssistantService}.
 */
final class IntentRules {

    private IntentRules() {
    }

    private static final List<String> GREETING = List.of("xin chao", "chao", "hello", "helo", "hi", "hey", "alo", "chao buoi sang",
            "chao buoi trua", "chao buoi toi", "yo", "hii");
    private static final List<String> THANKS = List.of("cam on", "thank", "thanks", "thank you", "tks", "thx", "ok", "oke", "okay", "okela",
            "duoc roi", "hay qua", "tuyet", "tuyet voi", "hieu roi", "biet roi", "vang", "da", "u", "uh", "um", "ukm");
    private static final List<String> GOODBYE = List.of("tam biet", "bye", "bye bye", "bai", "hen gap lai", "goodbye", "pp", "di ngu");
    /** Words that may come with a greeting or a thanks without making it a question. */
    private static final Set<String> COURTESY = Set.of("ban", "oi", "nhe", "nha", "a", "ah", "em", "anh", "chi", "minh", "nhieu", "rat",
            "qua", "ne", "vay", "bot", "bonbon", "ad", "admin", "shop", "tro", "ly", "ai", "lan", "nua", "luon", "the", "toi", "hihi", "haha");

    private static final List<String> ABOUT = List.of("ban la ai", "ban ten gi", "ban lam duoc gi", "ban giup duoc gi", "ban co the lam gi",
            "ban biet lam gi", "ban lam gi", "ban giup gi", "ban la gi", "ban la bot", "ban co phai nguoi", "tro ly la gi", "huong dan dung tro ly",
            "hoi duoc gi", "hoi gi duoc", "giup duoc gi", "lam duoc nhung gi", "co the hoi gi", "chatgpt", "gpt", "gemini", "ai tao ra ban",
            "ban co phai la", "ban la robot", "ban la ai a");
    private static final List<String> HISTORY = List.of("hoi gi", "hoi nhung gi", "hoi cai gi", "cau truoc", "cau hoi truoc", "nhac lai cau",
            "vua hoi", "da hoi", "nay hoi", "luc nay hoi", "ban nay hoi", "hoi luc nay", "hoi ban nay");
    private static final List<String> ORDER_WORDS = List.of("don", "don hang", "giao", "ship", "shipper");
    private static final List<String> MINE = List.of("cua toi", "cua minh", "cua em", "toi dat", "minh dat", "em dat", "trang thai", "o dau",
            "gan nhat", "vua dat", "giao chua", "bao gio", "toi chua", "den chua", "da giao", "dang giao", "toi dau", "den dau", "giao toi",
            "lau qua", "sao lau", "xong chua", "nhan chua", "duoc chua", "the nao roi", "sao roi");
    static final List<String> SHOP_HOURS = List.of("mo cua", "dong cua", "may gio", "gio mo", "gio dong", "con mo", "dang mo", "mo khong",
            "mo chua", "con ban", "nghi");
    static final List<String> SHOP_FEE = List.of("phi giao", "phi ship", "tien ship", "ship bao nhieu", "freeship", "free ship",
            "mien phi giao", "mien phi ship", "phi van chuyen");
    static final List<String> SHOP_MINIMUM = List.of("toi thieu", "don toi thieu", "dat toi thieu");
    static final List<String> SHOP_RATING = List.of("danh gia", "bao nhieu sao", "may sao", "review", "uy tin", "chat luong");
    static final List<String> SHOP_DISTANCE = List.of("gan nhat", "gan day", "xa khong", "bao xa", "bao nhieu km", "cach bao", "o dau",
            "dia chi");
    /** Size and portion: "size L", "pizza mấy inch", "ly bao nhiêu ml", "đủ mấy người ăn". */
    static final List<String> SIZE = List.of("size", "kich thuoc", "kich co", "co lon", "co nho", "co vua", "inch", "ml", "lit", "gram",
            "gam", "kg", "dinh luong", "khoi luong", "phan lon", "phan nho", "lon hay nho", "to hay nho", "lon khong", "to khong",
            "may nguoi an", "bao nhieu nguoi an", "du may nguoi", "an du khong", "du no khong", "bao nhieu mieng", "may mieng",
            "bao nhieu cai", "may cai", "bao nhieu cuon", "may cuon", "bao nhieu xien", "may xien");
    static final List<String> SHOP_DEALS = List.of("khuyen mai", "voucher", "ma giam", "giam gia", "uu dai", "sale");
    private static final List<String> SHOP_WORDS = List.of("quan", "quan nao", "cua hang", "tiem", "shop");
    private static final List<String> FOOD = List.of("an", "uong", "mon", "them", "doi", "bung", "goi y", "nen an", "bua", "do an",
            "do uong", "an vat", "an sang", "an trua", "an toi", "an dem", "healthy", "chay", "cay", "nong", "lanh", "mat", "ngot", "man",
            "nuoc", "com", "bun", "pho", "mi", "banh", "tra", "ca phe", "che", "lau", "nuong", "chien", "xao", "ga", "bo", "heo", "hai san",
            "pizza", "burger", "sushi", "sua", "kem", "trai cay", "sinh to", "an kieng", "giam can", "it dau", "an no", "no bung", "an gi",
            "uong gi", "an cai gi", "nguoi an", "dai tiec", "lien hoan");

    /** Greeting, thanks or goodbye when the message is only that (with "bạn ơi", "nhé"...), otherwise null. */
    static AssistantIntent courtesy(String question) {
        String padded = Folding.padded(question);
        AssistantIntent found = null;
        for (var group : List.of(java.util.Map.entry(AssistantIntent.GOODBYE, GOODBYE), java.util.Map.entry(AssistantIntent.THANKS, THANKS),
                java.util.Map.entry(AssistantIntent.GREETING, GREETING))) {
            for (String phrase : group.getValue().stream().sorted(Comparator.comparingInt(String::length).reversed()).toList()) {
                if (padded.contains(" " + phrase + " ")) {
                    padded = padded.replace(" " + phrase + " ", "  ");
                    if (found == null) {
                        found = group.getKey();
                    }
                }
            }
        }
        if (found == null) {
            return null;
        }
        boolean nothingElse = Folding.words(padded).stream().allMatch(COURTESY::contains);
        return nothingElse ? found : null;
    }

    static boolean about(String padded) {
        return Folding.hasAny(padded, ABOUT);
    }

    static boolean history(String padded) {
        return Folding.hasAny(padded, HISTORY) && !Folding.hasAny(padded, List.of("an gi", "uong gi", "mon gi"));
    }

    static boolean myOrder(String padded) {
        return Folding.hasAny(padded, ORDER_WORDS) && Folding.hasAny(padded, MINE) && !Folding.hasAny(padded, List.of("quan nao", "cach"));
    }

    /** Asks something a shop's card tells: hours, fee, minimum, rating, distance, deals; or about shops in general. */
    static boolean shopFacts(String padded) {
        return Folding.hasAny(padded, SHOP_HOURS) || Folding.hasAny(padded, SHOP_FEE) || Folding.hasAny(padded, SHOP_MINIMUM)
                || Folding.hasAny(padded, SHOP_RATING) || Folding.hasAny(padded, SHOP_DISTANCE) || Folding.hasAny(padded, SHOP_DEALS);
    }

    static boolean aboutShops(String padded) {
        return Folding.hasAny(padded, SHOP_WORDS);
    }

    static boolean size(String padded) {
        return Folding.hasAny(padded, SIZE);
    }

    static boolean food(String padded) {
        return Folding.hasAny(padded, FOOD);
    }
}
