package com.bonbon.backend.operation.statistics.controller;

import java.time.LocalDate;

import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.operation.statistics.dto.PlatformStatsViews;
import com.bonbon.backend.operation.statistics.services.AnomalyService;
import com.bonbon.backend.operation.statistics.services.PlatformStatisticsService;
import com.bonbon.backend.shared.insight.InsightClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.ADMIN_PLATFORM_STATS, description = "Số liệu toàn hệ thống cho quản trị viên: đơn, doanh thu, hoa hồng, cửa hàng và người dùng hoạt động, doanh thu theo cửa hàng, người dùng mới theo vai trò. Chỉ tính đơn đã giao, theo lúc giao, giờ Việt Nam, giống báo cáo của từng cửa hàng. Doanh thu là số khách đã trả (đo tăng trưởng); hoa hồng là thu nhập của nền tảng.")
@RestController
@RequestMapping("/api/stats")
@PreAuthorize("hasAuthority('platform-stats:read')")
class PlatformStatsController {

    private final PlatformStatisticsService statistics;
    private final AnomalyService anomalies;

    PlatformStatsController(PlatformStatisticsService statistics, AnomalyService anomalies) {
        this.statistics = statistics;
        this.anomalies = anomalies;
    }

    @Operation(operationId = "getPlatformOverview", summary = "Tổng quan hệ thống", description = "Số đơn đã giao, doanh thu gộp, hoa hồng, số cửa hàng và khách hoạt động trong khoảng `from`–`to` (mặc định 30 ngày gần nhất, gồm cả hai đầu), chia theo `granularity`: `day` (mặc định), `week` (từ thứ Hai) hoặc `month`. \"Hoạt động\" là có ít nhất một đơn đã giao trong khoảng. Trả mọi kỳ, kỳ không có đơn là 0.")
    @ApiError(status = 400, code = "INVALID_GRANULARITY", when = "`granularity` không phải day, week hoặc month.")
    @ApiError(status = 400, code = "INVALID_RANGE", when = "`from` sau `to`.")
    @ApiError(status = 400, code = "RANGE_TOO_LONG", when = "Quá nhiều kỳ (hơn 400); chia theo tuần hoặc tháng.")
    @GetMapping("/overview")
    PlatformStatsViews.Overview overview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String granularity) {
        return statistics.overview(from, to, granularity);
    }

    @Operation(operationId = "getPlatformDeliveryRunStats", summary = "Chuyến giao: đơn gom so với đơn lẻ", description = "Mọi cửa hàng, đơn đã giao trong khoảng `from`–`to` (mặc định 30 ngày gần nhất, theo lúc giao, giờ Việt Nam): số chuyến, đơn mỗi chuyến, thời gian giao trung bình và tỉ lệ trễ của đơn gom so với đơn đi lẻ.")
    @ApiError(status = 400, code = "INVALID_RANGE", when = "`from` sau `to`.")
    @GetMapping("/delivery-runs")
    com.bonbon.backend.operation.statistics.dto.StatsViews.DeliveryRuns deliveryRuns(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return statistics.deliveryRuns(from, to);
    }

    @Operation(operationId = "getRevenueByMerchant", summary = "Doanh thu theo cửa hàng", description = "Mỗi cửa hàng có đơn đã giao trong khoảng một dòng: số đơn, doanh thu gộp, hoa hồng. `sort` là `revenue` (mặc định), `orders`, `commission` hoặc `name`; `q` tìm theo tên, không phân biệt hoa thường và dấu. Khớp với báo cáo doanh thu của chính cửa hàng trong cùng khoảng.")
    @ApiError(status = 400, code = "INVALID_RANGE", when = "`from` sau `to`.")
    @ApiError(status = 400, code = "INVALID_SORT", when = "`sort` không hợp lệ.")
    @ApiError(status = 400, code = "INVALID_PAGE", when = "`page` âm hoặc `size` ngoài 1–100.")
    @GetMapping("/revenue-by-merchant")
    PlatformStatsViews.MerchantPage revenueByMerchant(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String sort,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return statistics.revenueByMerchant(from, to, sort, q, page, size);
    }

    @Operation(operationId = "getUserGrowth", summary = "Người dùng mới theo vai trò", description = "Số vai trò khách và người bán mới được thêm trong khoảng (theo ngày vai trò được thêm, không phải ngày tạo tài khoản), chia theo `granularity`. Mặc định 30 ngày gần nhất.")
    @ApiError(status = 400, code = "INVALID_GRANULARITY", when = "`granularity` không phải day, week hoặc month.")
    @ApiError(status = 400, code = "INVALID_RANGE", when = "`from` sau `to`.")
    @ApiError(status = 400, code = "RANGE_TOO_LONG", when = "Quá nhiều kỳ (hơn 400); chia theo tuần hoặc tháng.")
    @GetMapping("/user-growth")
    PlatformStatsViews.UserGrowth userGrowth(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String granularity) {
        return statistics.userGrowth(from, to, granularity);
    }

    @Operation(operationId = "getAnomalies", summary = "Điểm bất thường", description = "Những con số tuần qua (hôm qua và 6 ngày trước, giờ Việt Nam) lệch xa mức thường thấy: chỉ số toàn sàn theo ngày so với cùng thứ của 4 tuần trước; cửa hàng có số đơn tăng vọt, giảm mạnh, tỷ lệ đơn hỏng tăng hoặc một khách chiếm phần lớn đơn; một máy cài app hay một số điện thoại nhận hàng dùng cho nhiều tài khoản khách (30 ngày); từ khoá nhiều người tìm mà không ra kết quả. Mỗi mục chỉ nêu cái gì lệch và so với gì, không kết luận vi phạm: quản trị viên mở cửa hàng hoặc tài khoản để xem và tự quyết.")
    @ApiError(status = 503, code = "ANOMALIES_UNAVAILABLE", when = "Dịch vụ phân tích đang tắt hoặc không trả lời kịp.")
    @GetMapping("/anomalies")
    InsightClient.Anomalies anomalies() {
        return anomalies.anomalies();
    }
}
