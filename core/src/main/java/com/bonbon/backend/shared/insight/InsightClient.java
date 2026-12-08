package com.bonbon.backend.shared.insight;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Core's way to the insight service (behaviour analysis, Python), which sits behind core on the private network. Every call may
 * come back empty: insight off, down, slow or answering nonsense. Callers then keep their usual behaviour; insight only ever makes
 * things more personal, never makes them work.
 */
public interface InsightClient {

    /**
     * Scores the shops of a customer's home page. Empty when insight cannot answer in time.
     */
    Optional<HomeRanking> rankHome(UUID customerId, List<UUID> shopIds, Instant at);

    /**
     * {@code scores}: higher first, missing means 0. {@code dishes}: per shop, the dishes that fit the customer best, best first
     * (only those with a reason to move up).
     */
    record HomeRanking(Map<UUID, Double> scores, Map<UUID, List<UUID>> dishes) {
    }

    /**
     * What a shop's customers did in [from, to) and in [previousFrom, previousTo). Empty when insight cannot answer.
     */
    Optional<ShopTrends> shopTrends(UUID shopId, Instant from, Instant to, Instant previousFrom, Instant previousTo);

    @Schema(name = "InsightShopTrends")
    record ShopTrends(Funnel current, Funnel previous, List<DishTrend> dishes, List<Daypart> dayparts, List<Source> sources, List<Term> terms) {
    }

    @Schema(name = "TrendFunnel", description = "Số người đi qua từng bước trong một khoảng. Người được đếm theo máy cài app: một người mở quán năm lần vẫn là một.")
    record Funnel(
            @Schema(description = "Số người thấy quán trong một danh sách (trang chủ, tìm kiếm, danh mục...).") long shown,
            @Schema(description = "Số người mở trang quán.") long viewed,
            @Schema(description = "Số người thêm món của quán vào giỏ.") long added,
            @Schema(description = "Số người bắt đầu đặt hàng ở quán.") long checkout,
            @Schema(description = "Số khách đã đặt đơn (không tính đơn bị huỷ).") long ordered,
            @Schema(description = "Số đơn đã đặt (không tính đơn bị huỷ).") long orders) {
    }

    @Schema(name = "TrendDish", description = "Một món: số người xem, số người thêm vào giỏ, số phần bán, kỳ này và kỳ trước.")
    record DishTrend(
            UUID id,
            @Schema(description = "Tên món hiện tại.") String name,
            long viewed, long added, @Schema(description = "Số phần trong các đơn không bị huỷ.") long sold,
            long previousViewed, long previousAdded, long previousSold) {
    }

    @Schema(name = "TrendDaypart", description = "Một buổi trong ngày, giờ Việt Nam: MORNING 5–10h, LUNCH 10–14h, AFTERNOON 14–17h, EVENING 17–21h, NIGHT 21–5h.")
    record Daypart(
            @Schema(allowableValues = {"MORNING", "LUNCH", "AFTERNOON", "EVENING", "NIGHT"}) String part,
            @Schema(description = "Số người mở trang quán vào buổi này.") long viewed,
            @Schema(description = "Số đơn đặt vào buổi này.") long orders,
            long previousViewed, long previousOrders) {
    }

    @Schema(name = "TrendSource", description = "Nơi khách mở trang quán từ đó.")
    record Source(
            @Schema(allowableValues = {"HOME", "SEARCH", "CATEGORY", "FAVORITES", "ORDERS", "ASSISTANT", "NOTIFICATION", "LINK", "CART", "OTHER"}) String surface,
            long viewed, long previousViewed) {
    }

    @Schema(name = "TrendSearchTerm", description = "Một từ khách quanh quán (trong bán kính giao) đã tìm. Chỉ hiện khi có ít nhất 3 người khác nhau tìm trong kỳ.")
    record Term(
            @Schema(description = "Từ đã tìm, chữ thường.") String term,
            @Schema(description = "Số người đã tìm từ này trong kỳ.") long searchers,
            @Schema(description = "Số người đã tìm từ này kỳ trước.") long previousSearchers,
            @Schema(description = "Số món đang có của quán mà tên chứa từ này (không phân biệt dấu).") long matchingDishes) {
    }

    /**
     * What left its usual range over the last full week before {@code at} (shared accounts: the last 30 days). Empty when insight
     * cannot answer.
     */
    Optional<Anomalies> anomalies(Instant at);

    @Schema(name = "Anomalies", description = "Những con số lệch khỏi mức thường thấy, để quản trị viên xem thêm. Chỉ nêu cái gì lệch, lệch bao nhiêu và so với gì: không kết luận vi phạm.")
    record Anomalies(
            @Schema(description = "Ngày đầu của tuần được xét (giờ Việt Nam).") LocalDate since,
            @Schema(description = "Ngày cuối, gồm cả ngày này (hôm qua).") LocalDate until,
            List<Anomaly> findings) {
    }

    @Schema(name = "Anomaly", description = """
            Một điểm lệch. `kind`:
            - `PLATFORM_METRIC`: chỉ số toàn sàn của một ngày (`day`) khác xa trung vị của cùng thứ trong 4 tuần trước (`expected`). `metric`: ORDERS, FAILED_SHARE (tỷ lệ đơn bị từ chối/huỷ/không giao được), AVERAGE_ORDER_VALUE, NEW_CUSTOMERS, ACTIVE_DEVICES, EMPTY_SEARCH_SHARE (tỷ lệ lượt tìm không ra kết quả).
            - `SHOP_ORDERS_SPIKE` / `SHOP_ORDERS_DROP`: số đơn tuần qua của quán (`value`) so với trung bình mỗi tuần của 4 tuần trước (`expected`).
            - `SHOP_FAILED_SHARE`: tỷ lệ đơn hỏng tuần qua so với 4 tuần trước.
            - `SHOP_ONE_CUSTOMER`: một khách (`accounts[0]`) chiếm phần lớn (`value`) trong `count` đơn tuần qua của quán.
            - `SHARED_DEVICE`: một máy cài app dùng `count` tài khoản khách trong 30 ngày.
            - `SHARED_PHONE`: một số điện thoại nhận hàng (chỉ hiện 3 số cuối, ở `subjectName`) của `value` tài khoản trong 30 ngày; `count` là số đơn có dùng voucher.
            - `SEARCH_NO_RESULT`: từ khoá (`subjectName`) `count` người tìm tuần qua mà không ra kết quả.""")
    record Anomaly(
            @Schema(allowableValues = {"PLATFORM_METRIC", "SHOP_ORDERS_SPIKE", "SHOP_ORDERS_DROP", "SHOP_FAILED_SHARE", "SHOP_ONE_CUSTOMER", "SHARED_DEVICE",
                    "SHARED_PHONE", "SEARCH_NO_RESULT"}) String kind,
            @Schema(allowableValues = {"PLATFORM", "SHOP", "DEVICE", "PHONE", "TERM"}) String subjectType,
            @Schema(description = "Id cửa hàng (SHOP) hoặc máy cài app (DEVICE).") String subjectId,
            @Schema(description = "Tên cửa hàng, số điện thoại đã che hoặc từ khoá.") String subjectName,
            String metric,
            @Schema(description = "Ngày được nói tới, với chỉ số theo ngày.") LocalDate day,
            @Schema(description = "Giá trị thấy được; tỷ lệ là số từ 0 đến 1.") double value,
            @Schema(description = "Mức thường thấy để so; null khi không có.") Double expected,
            @Schema(description = "Số đơn, tài khoản hoặc người mà điểm lệch dựa trên.") long count,
            @Schema(description = "Các tài khoản khách liên quan.") List<UUID> accounts) {
    }
}
