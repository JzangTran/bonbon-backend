package com.bonbon.backend.marketplace.merchantapproval.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.marketplace.merchant.services.ShopApplicationsService;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.format.annotation.DateTimeFormat;

public final class ReviewDtos {

    private ReviewDtos() {
    }

    /** One queue row; {@code resubmitted} marks a shop that was rejected before. */
    @Schema(name = "ShopReviewQueueRow")
    public record QueueRow(ShopApplicationsService.Summary shop, boolean resubmitted) {
    }

    /** The optional filters of the review queue, applied after the status and the search. */
    public record QueueFilter(
            @Parameter(description = "Tỉnh hoặc thành phố, không phân biệt dấu và tiền tố \"Thành phố\", \"Tỉnh\".") String province,
            @Parameter(description = "Loại hình kinh doanh: `INDIVIDUAL` (cá nhân) hoặc `HOUSEHOLD` (hộ kinh doanh).") String businessType,
            @Parameter(description = "`true`: chỉ hồ sơ gửi lại sau khi bị từ chối; `false`: chỉ hồ sơ gửi lần đầu.") Boolean resubmitted,
            @Parameter(description = "`false`: chỉ hồ sơ có chủ tài khoản nhận tiền khác tên trên giấy tờ.") Boolean holderMatches,
            @Parameter(description = "Gửi từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate submittedFrom,
            @Parameter(description = "Gửi đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate submittedTo,
            @Parameter(description = "`oldest` (mặc định, chờ lâu nhất trước) hoặc `newest`.") String sort) {

        public static final QueueFilter NONE = new QueueFilter(null, null, null, null, null, null, null);
    }

    @Schema(name = "ShopReviewDecision")

    public record Decision(String decision, String reason, UUID decidedBy, Instant decidedAt) {
    }

    /** The application plus its earlier decisions, newest first. */
    @Schema(name = "ShopReviewApplication")
    public record Application(ShopApplicationsService.Detail shop, List<Decision> history) {
    }

    /** A shop after the review: the application, its decisions, every suspension and the shops that look like it. */
    @Schema(name = "AdminMerchantDetail")
    public record MerchantDetail(ShopApplicationsService.Detail shop, List<Decision> decisions, List<SuspensionDtos.Suspension> suspensions,
            List<ShopApplicationsService.Duplicate> duplicates) {
    }

    @Schema(name = "ShopRejectRequest")

    public record RejectRequest(@NotBlank @Size(min = 5, max = 1000) String reason) {
    }

    @Schema(name = "DeliveryRadiusCapSetting")

    public record RadiusCap(@NotNull @DecimalMin("0.5") @DecimalMax("50") @Digits(integer = 2, fraction = 1)
            BigDecimal maxRadiusKm) {
    }
}
