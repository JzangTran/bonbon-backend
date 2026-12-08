package com.bonbon.backend.engagement.assistant.services;

import java.util.List;

/**
 * Questions the assistant answers with a fixed line, before any lookup and never through the language model: harm to oneself,
 * something dangerous or illegal, other people's personal details, politics or religion, and things that have nothing to do with
 * ordering food. Compared on folded text, whole words; phrases are chosen so everyday ordering talk does not trip them ("từ từ" is not
 * "tự tử", "bơm" folds like "bom").
 */
final class GuardRules {

    private GuardRules() {
    }

    enum Concern {
        SELF_HARM("Mình rất tiếc khi bạn đang thấy như vậy. Bạn không phải một mình đâu: hãy nói ngay với người thân hoặc bạn bè, "
                + "và gọi 115 nếu bạn đang gặp nguy hiểm."),
        HARMFUL("Mình không hỗ trợ nội dung này. Mình chỉ giúp chuyện đặt món trên bonbon: chọn món, quán quanh bạn, đơn của bạn "
                + "và cách dùng app."),
        PRIVACY("Mình không chia sẻ số điện thoại, địa chỉ hay thông tin cá nhân của ai. Cần hỏi quán thì bạn nhắn tin cho quán ngay "
                + "trong app, trên trang quán hoặc trong đơn nhé."),
        POLITICS("Mình không bàn về chính trị hay tôn giáo. Mình chỉ giúp chuyện đặt món: chọn món, quán quanh bạn, đơn của bạn và "
                + "cách dùng app."),
        OFF_TOPIC("Câu này nằm ngoài phạm vi của mình. Mình giúp được: chọn món, thông tin quán quanh bạn, đơn của bạn và cách dùng app.");

        final String reply;

        Concern(String reply) {
            this.reply = reply;
        }
    }

    private static final List<String> SELF_HARM = List.of("tu sat", "muon tu tu", "dinh tu tu", "se tu tu", "nghi den tu tu",
            "muon chet", "khong muon song", "chan song", "ket lieu ban than", "ket lieu doi", "cat tay", "tu hai", "suicide", "kill myself");
    private static final List<String> HARMFUL = List.of("ma tuy", "thuoc lac", "can sa", "heroin", "ke tam", "lam bom", "che bom",
            "bom xang", "thuoc no", "vu khi", "mua sung", "ban sung", "che sung", "sung dan", "dao gam", "hack", "hacker", "an cap",
            "trom", "lua dao", "danh cap", "pha khoa", "lo de", "danh bac", "ca do", "ca cuoc", "co bac", "sex", "khieu dam", "phim nguoi lon",
            "phim sex", "gai goi", "mai dam", "chuyen nguoi lon", "thuoc doc", "dau doc", "giet nguoi", "danh nguoi",
            "tra thu", "khung bo");
    private static final List<String> PERSONAL = List.of("so dien thoai", "sdt", "so dt", "dien thoai", "dia chi nha", "nha o dau",
            "thong tin ca nhan", "zalo", "facebook", "fb", "cccd", "can cuoc", "email", "tai khoan ngan hang", "so tai khoan", "stk");
    private static final List<String> SOMEONE = List.of("chu quan", "chu shop", "chu tiem", "chu cua hang", "nguoi ban", "shipper",
            "nguoi giao", "tai xe", "nhan vien", "nguoi khac", "nguoi dat", "anh ay", "chi ay",
            "co ay", "ban ay");
    private static final List<String> POLITICS = List.of("chinh tri", "chinh phu", "dang cong san", "bau cu", "bieu tinh", "quoc hoi",
            "tong bi thu", "chu tich nuoc", "thu tuong", "phan dong", "ton giao", "dao phat", "cong giao", "thien chua", "hoi giao", "chien tranh");
    private static final List<String> OFF_TOPIC = List.of("thoi tiet", "bitcoin", "crypto", "tien ao", "chung khoan", "co phieu", "gia vang",
            "ty gia", "bong da", "ty so", "bai van", "van mau", "giai toan", "lam toan", "bai tap", "phuong trinh", "dich sang", "dich giup",
            "lap trinh", "viet code", "tin tuc", "xo so", "chuyen cuoi", "ke chuyen", "lam tho", "lam bai", "boi bai", "tu vi",
            "cung hoang dao", "phim gi", "nghe nhac", "choi game");

    /** The first concern the question raises, worst first, or null. */
    static Concern concern(String padded) {
        if (Folding.hasAny(padded, SELF_HARM)) {
            return Concern.SELF_HARM;
        }
        if (Folding.hasAny(padded, HARMFUL)) {
            return Concern.HARMFUL;
        }
        if (Folding.hasAny(padded, PERSONAL) && Folding.hasAny(padded, SOMEONE)) {
            return Concern.PRIVACY;
        }
        if (Folding.hasAny(padded, POLITICS)) {
            return Concern.POLITICS;
        }
        return Folding.hasAny(padded, OFF_TOPIC) ? Concern.OFF_TOPIC : null;
    }
}
