package com.bonbon.backend.shared.openapi;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The names of the API reference sections, grouped by who calls them. Controllers use these constants in
 * {@code @Tag}, so a name is changed in one place and the groups below always match.
 */
public final class ApiTags {

    private ApiTags() {
    }

    // Chung: everyone
    public static final String LOGIN = "Đăng nhập";
    public static final String REGISTRATION = "Đăng ký & xác thực email";
    public static final String SESSION = "Phiên & mật khẩu";
    public static final String ACCOUNT = "Tài khoản";
    public static final String NOTIFICATIONS = "Thông báo";
    public static final String CHAT = "Trò chuyện";
    public static final String HELP_CENTER = "Trợ giúp";
    public static final String SUPPORT_TICKETS = "Phiếu hỗ trợ";
    public static final String CONTACT = "Liên hệ hỗ trợ";
    public static final String REPORTS = "Báo cáo vi phạm";
    public static final String HELP_CHAT = "Hỏi đáp tự động";
    public static final String PUSH_DEVICES = "Thiết bị nhận thông báo đẩy";
    public static final String ADDRESS_SUGGESTIONS = "Gợi ý địa chỉ";
    public static final String CATEGORIES = "Ngành hàng";
    public static final String APP_CONFIG = "Cấu hình app";
    public static final String LEGAL = "Điều khoản & chính sách";
    public static final String DEVELOPERS = "Lập trình viên — Truy cập API";
    public static final String PAYMENT_WEBHOOK = "Cổng thanh toán (webhook)";

    // Khách
    public static final String CUSTOMER_ADDRESSES = "Khách — Địa chỉ giao hàng";
    public static final String CUSTOMER_BROWSE = "Khách — Tìm quán & thực đơn";
    public static final String CUSTOMER_FAVORITES = "Khách — Quán yêu thích & ẩn quán";
    public static final String CUSTOMER_ORDERS = "Khách — Đơn hàng";
    public static final String GROUP_ORDERS = "Khách — Đặt nhóm";
    public static final String CUSTOMER_ORDER_CASES = "Khách — Khiếu nại đơn";
    public static final String CUSTOMER_REVIEWS = "Khách — Đánh giá";
    public static final String CUSTOMER_PAYMENTS = "Khách — Cài đặt thanh toán";
    public static final String CUSTOMER_ACTIVITY = "Khách — Hoạt động trong app";

    // Người bán
    public static final String SELLER_OPEN_SHOP = "Người bán — Mở cửa hàng";
    public static final String SELLER_SHOP = "Người bán — Thông tin cửa hàng";
    public static final String SELLER_MENU = "Người bán — Thực đơn";
    public static final String SELLER_VOUCHERS = "Người bán — Voucher";
    public static final String SELLER_OPTIONS = "Người bán — Nhóm lựa chọn";
    public static final String SELLER_ORDERS = "Người bán — Đơn hàng";
    public static final String SELLER_DELIVERY_RUNS = "Người bán — Chuyến giao";
    public static final String SELLER_ORDER_CASES = "Người bán — Khiếu nại đơn";
    public static final String SELLER_PERFORMANCE = "Người bán — Hiệu suất";
    public static final String SELLER_REVIEWS = "Người bán — Đánh giá";
    public static final String SELLER_EARNINGS = "Người bán — Thu nhập";
    public static final String SELLER_STATS = "Người bán — Thống kê";
    public static final String SELLER_CATEGORY_CASES = "Người bán — Món sai ngành";
    public static final String SELLER_TEAM = "Người bán — Tài khoản chính & thành viên";

    // Quản trị
    public static final String ADMIN_ADMINS = "Quản trị — Quản trị viên";
    public static final String ADMIN_CATEGORIES = "Quản trị — Ngành hàng";
    public static final String ADMIN_DISH_CATEGORIES = "Quản trị — Món sai ngành";
    public static final String ADMIN_SHOP_REVIEW = "Quản trị — Duyệt cửa hàng";
    public static final String ADMIN_REVIEWS = "Quản trị — Kiểm duyệt đánh giá";
    public static final String ADMIN_REFUNDS = "Quản trị — Hoàn tiền";
    public static final String ADMIN_COMMISSION = "Quản trị — Hoa hồng";
    public static final String ADMIN_SETTLEMENT = "Quản trị — Đối soát";
    public static final String ADMIN_ORDER_CASES = "Quản trị — Khiếu nại đơn";
    public static final String ADMIN_STUCK_DELIVERIES = "Quản trị — Đơn giao bị kẹt";
    public static final String ADMIN_PENALTIES = "Quản trị — Điểm phạt";
    public static final String ADMIN_CONVERSATIONS = "Quản trị — Đọc trò chuyện";
    public static final String ADMIN_PLATFORM_STATS = "Quản trị — Thống kê hệ thống";
    public static final String ADMIN_MERCHANTS = "Quản trị — Cửa hàng & vùng phủ";
    public static final String ADMIN_LEGAL = "Quản trị — Văn bản pháp lý";
    public static final String ADMIN_APP_CONFIG = "Quản trị — Cấu hình app";
    public static final String ADMIN_OPS = "Quản trị — Hạ tầng";
    public static final String ADMIN_HELP = "Quản trị — Trợ giúp";
    public static final String ADMIN_TICKETS = "Quản trị — Phiếu hỗ trợ";
    public static final String ADMIN_CONTACT = "Quản trị — Liên hệ";
    public static final String ADMIN_LOOKUP = "Quản trị — Tra cứu đơn & khách";
    public static final String ADMIN_REPORTS = "Quản trị — Báo cáo vi phạm";
    public static final String ADMIN_ASSISTANT = "Quản trị — Hỏi AI";

    /** Sidebar groups of the reference (the {@code x-tagGroups} extension Scalar reads), in display order. */
    public static final Map<String, List<String>> GROUPS = groups();

    private static Map<String, List<String>> groups() {
        Map<String, List<String>> g = new LinkedHashMap<>();
        g.put("Chung", List.of(LOGIN, REGISTRATION, SESSION, ACCOUNT, NOTIFICATIONS, CHAT, HELP_CENTER, SUPPORT_TICKETS, CONTACT, REPORTS, HELP_CHAT, PUSH_DEVICES, ADDRESS_SUGGESTIONS, CATEGORIES, LEGAL, APP_CONFIG, PAYMENT_WEBHOOK, DEVELOPERS));
        g.put("Khách", List.of(CUSTOMER_ADDRESSES, CUSTOMER_BROWSE, CUSTOMER_FAVORITES, CUSTOMER_ORDERS, GROUP_ORDERS, CUSTOMER_ORDER_CASES, CUSTOMER_REVIEWS, CUSTOMER_PAYMENTS, CUSTOMER_ACTIVITY));
        g.put("Người bán", List.of(SELLER_OPEN_SHOP, SELLER_SHOP, SELLER_MENU, SELLER_VOUCHERS, SELLER_OPTIONS, SELLER_ORDERS, SELLER_DELIVERY_RUNS, SELLER_ORDER_CASES, SELLER_PERFORMANCE, SELLER_REVIEWS, SELLER_EARNINGS, SELLER_STATS, SELLER_CATEGORY_CASES, SELLER_TEAM));
        g.put("Quản trị", List.of(ADMIN_ADMINS, ADMIN_CATEGORIES, ADMIN_DISH_CATEGORIES, ADMIN_SHOP_REVIEW, ADMIN_REVIEWS, ADMIN_REFUNDS, ADMIN_COMMISSION, ADMIN_SETTLEMENT, ADMIN_ORDER_CASES, ADMIN_STUCK_DELIVERIES, ADMIN_PENALTIES, ADMIN_CONVERSATIONS, ADMIN_REPORTS, ADMIN_LOOKUP, ADMIN_HELP, ADMIN_TICKETS, ADMIN_CONTACT, ADMIN_ASSISTANT, ADMIN_PLATFORM_STATS, ADMIN_MERCHANTS, ADMIN_LEGAL, ADMIN_APP_CONFIG, ADMIN_OPS));
        return g;
    }
}
