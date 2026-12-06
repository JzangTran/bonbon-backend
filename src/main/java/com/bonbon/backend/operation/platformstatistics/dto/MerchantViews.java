package com.bonbon.backend.operation.platformstatistics.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public final class MerchantViews {

    private MerchantViews() {
    }

    @Schema(name = "MerchantDirectoryRow")
    public record Row(
            UUID vendorId,
            String name,
            @Schema(description = "Đường dẫn logo của quán, rỗng khi quán chưa có logo.") String logoUrl,
            String ward,
            String province,
            @Schema(description = "PENDING, APPROVED, REJECTED, SUSPENDED hoặc CLOSED.") String status,
            BigDecimal deliveryRadiusKm,
            @Schema(description = "Điểm trung bình, rỗng khi chưa có đánh giá.") Double ratingAverage,
            int ratingCount,
            @Schema(description = "Số đơn đã giao từ trước đến nay.") long deliveredOrders,
            @Schema(description = "Tổng điểm phạt còn hiệu lực.") int activePoints,
            @Schema(description = "Đang bị hạn chế hiển thị vì điểm phạt.") boolean performanceRestricted,
            @Schema(description = "Giai đoạn nợ hoa hồng: NONE, OVERDUE, RESTRICTED, PAUSED hoặc REVIEW.") String commissionStage,
            @Schema(description = "Có lịch đình chỉ chưa áp dụng hoặc đang bị đình chỉ: SCHEDULED, APPLIED; rỗng nếu không.") String suspension,
            Instant createdAt,
            @Schema(description = "Số đơn đã giao trong từng tuần của 8 tuần gần nhất, tuần cũ nhất trước; mỗi tuần là 7 ngày tính lùi từ lúc xem.")
            List<Integer> weeklyDelivered) {

        public Row withWeekly(List<Integer> weeks) {
            return new Row(vendorId, name, logoUrl, ward, province, status, deliveryRadiusKm, ratingAverage, ratingCount, deliveredOrders, activePoints,
                    performanceRestricted, commissionStage, suspension, createdAt, weeks);
        }
    }

    @Schema(name = "MerchantDirectoryPage")
    public record Page(List<Row> items, int page, int size, long total) {
    }

    @Schema(name = "CoverageShop")
    public record CoverageShop(
            UUID vendorId,
            String name,
            String address,
            String ward,
            String province,
            double lat,
            double lng,
            BigDecimal radiusKm,
            @Schema(description = "Số đơn đã giao: dấu hiệu hoạt động, không phải bộ lọc phạm vi.") long deliveredOrders,
            @Schema(description = "Bán kính trung vị của các quán cùng tỉnh hoặc thành.") BigDecimal provinceMedianRadiusKm,
            @Schema(description = "Bán kính lớn hơn `outlierFactor` lần trung vị cùng tỉnh: chỉ để quản trị viên xem kỹ, không bị hạn chế tự động.") boolean outlier) {
    }

    @Schema(name = "AreaCoverage", description = "Vùng phủ thực tế do bán kính giao riêng của từng quán tạo thành. Chỉ đọc.")
    public record Coverage(double outlierFactor, List<CoverageShop> items) {
    }

    /** The optional filters of the shop list; every one left out widens the list. */
    public record Filter(
            @Parameter(description = "Tỉnh hoặc thành phố, không phân biệt dấu và tiền tố \"Thành phố\", \"Tỉnh\".") String province,
            @Parameter(description = "Điểm đánh giá trung bình thấp nhất, 1–5.") Double minRating,
            @Parameter(description = "Điểm đánh giá trung bình cao nhất, 1–5.") Double maxRating,
            @Parameter(description = "`true`: chỉ quán chưa có đánh giá nào.") Boolean unrated,
            @Parameter(description = "Điểm phạt còn hiệu lực thấp nhất.") Integer minPoints,
            @Parameter(description = "`true`: chỉ quán bị hạn chế hiển thị; `false`: chỉ quán không bị.") Boolean restricted,
            @Parameter(description = "`true`: chỉ quán đang nợ hoa hồng quá hạn ở bất kỳ giai đoạn nào.") Boolean commissionDebt,
            @Parameter(description = "`true`: chỉ quán đang nhận đơn; `false`: chỉ quán đang tạm ngưng nhận đơn.") Boolean acceptingOrders,
            @Parameter(description = "Số đơn đã giao thấp nhất.") Integer minOrders,
            @Parameter(description = "Tạo từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @Parameter(description = "Tạo đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @Parameter(description = "`newest` (mặc định), `oldest`, `rating`, `orders`, `points` hoặc `name`.") String sort) {

        public static final Filter NONE = new Filter(null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** The numbers above the shop list. */
    @Schema(name = "MerchantSummary")
    public record Summary(
            @Schema(description = "Quán đang hoạt động.") long approved,
            @Schema(description = "Quán đang hoạt động mà tạm ngưng nhận đơn.") long notAccepting,
            @Schema(description = "Hồ sơ chờ duyệt.") long pending,
            @Schema(description = "Hồ sơ chờ duyệt đã gửi hơn 48 giờ.") long pendingOver48h,
            @Schema(description = "Quán nợ hoa hồng quá hạn, mọi giai đoạn.") long commissionDebt,
            @Schema(description = "Quán bị đình chỉ.") long suspended,
            @Schema(description = "Quán bị hạn chế hiển thị vì tỷ lệ đơn lỗi.") long restricted,
            @Schema(description = "Quán được duyệt trong 30 ngày qua.") long approvedLast30Days) {
    }
}
