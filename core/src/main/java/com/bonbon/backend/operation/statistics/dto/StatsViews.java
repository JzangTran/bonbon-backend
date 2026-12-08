package com.bonbon.backend.operation.statistics.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.shared.insight.InsightClient;
import io.swagger.v3.oas.annotations.media.Schema;

public final class StatsViews {

    private StatsViews() {
    }

    @Schema(name = "RevenueReport", description = "Doanh thu gộp của các đơn đã giao trong khoảng thời gian, theo từng ngày, tuần hoặc tháng.")
    public record Revenue(
            LocalDate from,
            LocalDate to,
            @Schema(description = "day, week (bắt đầu từ thứ Hai) hoặc month, theo giờ Việt Nam.") String granularity,
            Totals totals,
            @Schema(description = "Mọi kỳ trong khoảng, kể cả kỳ không có đơn nào (0), cũ nhất trước: sẵn để vẽ biểu đồ.") List<Bucket> buckets) {
    }

    @Schema(name = "RevenueTotals")
    public record Totals(
            @Schema(description = "Số đơn đã giao.") long orders,
            @Schema(description = "Tổng khách đã trả, gồm phí giao hàng, chưa trừ hoa hồng.") long revenue,
            @Schema(description = "Giá trị đơn trung bình; 0 khi chưa có đơn.") long averageOrderValue) {
    }

    @Schema(name = "RevenueBucket")
    public record Bucket(
            @Schema(description = "Ngày đầu kỳ.") LocalDate start,
            long orders,
            long revenue,
            long averageOrderValue) {
    }

    @Schema(name = "TopDishes", description = "Món bán chạy: xếp theo số lượng bán của các đơn đã giao.")
    public record TopDishes(LocalDate from, LocalDate to, List<Dish> items) {
    }

    @Schema(name = "DishTrends", description = "Số phần bán của từng món theo tuần, các tuần gần nhất; món không bán được phần nào trong khoảng này không có trong danh sách.")
    public record DishTrends(@Schema(description = "Số tuần của mỗi dãy.") int weeks, List<DishTrend> items) {
    }

    @Schema(name = "DishTrend")
    public record DishTrend(
            UUID menuItemId,
            @Schema(description = "Số phần đã bán (đơn đã giao) trong từng tuần, tuần cũ nhất trước; mỗi tuần là 7 ngày tính lùi từ lúc xem.") List<Integer> weeklyQuantity) {
    }

    @Schema(name = "BestSellingDish")
    public record Dish(
            UUID menuItemId,
            @Schema(description = "Tên món lúc khách đặt (món đã đổi tên hoặc xoá vẫn hiện tên cũ).") String name,
            @Schema(description = "Số phần đã bán.") long quantity,
            @Schema(description = "Tiền món của các phần đó (gồm lựa chọn thêm, không gồm phí giao).") long revenue) {
    }

    @Schema(name = "ShopTrends", description = "Khách đã làm gì với quán trong khoảng đã chọn, cạnh khoảng dài bằng thế ngay trước đó. Chỉ là số đếm, không kèm nhận định.")
    public record Trends(
            LocalDate from,
            LocalDate to,
            @Schema(description = "Ngày đầu của khoảng so sánh (dài bằng khoảng đã chọn, ngay trước nó).") LocalDate previousFrom,
            LocalDate previousTo,
            InsightClient.Funnel current,
            InsightClient.Funnel previous,
            @Schema(description = "Tối đa 30 món có nhiều người xem hoặc bán nhiều nhất, kể cả món chỉ có số liệu ở kỳ trước.") List<InsightClient.DishTrend> dishes,
            @Schema(description = "Năm buổi trong ngày, sáng trước.") List<InsightClient.Daypart> dayparts,
            @Schema(description = "Nơi khách mở trang quán, nhiều nhất trước.") List<InsightClient.Source> sources,
            @Schema(description = "Tối đa 10 từ được nhiều người quanh quán tìm nhất trong kỳ.") List<InsightClient.Term> terms) {
    }
}
