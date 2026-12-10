package com.bonbon.backend.marketplace.merchant.dto;

import com.bonbon.backend.shared.validation.VnPhone;
import com.bonbon.backend.shared.validation.RealEmail;
import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.media.Schema;

/** Requests of an approved shop editing itself (edit-store-info.md, pause-orders.md). */
public final class ShopProfileRequests {

    private ShopProfileRequests() {
    }

    @Schema(name = "CloseShopRequest")
    public record Close(
            @Schema(description = "STOP_SELLING (không bán nữa), RELOCATING (chuyển đi), TOO_FEW_ORDERS (ít đơn) hoặc OTHER (khác, cần ghi rõ).")
            @NotNull @Pattern(regexp = "STOP_SELLING|RELOCATING|TOO_FEW_ORDERS|OTHER", message = "Lý do không hợp lệ.") String reason,
            @Schema(description = "Ghi rõ lý do; bắt buộc khi lý do là OTHER.") @Size(max = 500) String reasonText) {
    }

    /**
     * Only the fields present change. A new place (province, ward or map point) sends the shop back to review; everything else
     * applies at once. {@code clearFreeDeliveryThreshold} / {@code clearMinOrderValue} remove those options.
     */
    @Schema(name = "ShopProfileUpdateRequest")
    public record Update(
            @Size(min = 1, max = 100) String name,
            @VnPhone(kind = VnPhone.Kind.ANY, message = "Số điện thoại không hợp lệ: số di động hoặc số bàn có mã vùng, ví dụ 0912345678 hay 02838123456") String phone,
            @RealEmail @Size(max = 255) String email,
            @io.swagger.v3.oas.annotations.media.Schema(description = "Trang web hoặc trang mạng xã hội của quán, bắt đầu bằng `http://` hoặc `https://`; chuỗi rỗng để xoá.")
            @Size(max = 300) @jakarta.validation.constraints.Pattern(regexp = "^$|^https?://\\S+$", message = "Địa chỉ trang web phải bắt đầu bằng http:// hoặc https://") String website,
            @Min(1) @Max(1000) Integer provinceCode,
            @Min(1) @Max(100_000) Integer wardCode,
            @Size(max = 200) String addressDetail,
            @DecimalMin("6.0") @DecimalMax("24.0") Double lat,
            @DecimalMin("102.0") @DecimalMax("118.0") Double lng,
            @DecimalMin("0.1") @DecimalMax("99.9") @Digits(integer = 2, fraction = 1) BigDecimal deliveryRadiusKm,
            @PositiveOrZero @Max(1_000_000) Integer deliveryFee,
            @PositiveOrZero @Max(100_000_000) Integer freeDeliveryThreshold,
            @PositiveOrZero @Max(100_000_000) Integer minOrderValue,
            Boolean clearFreeDeliveryThreshold,
            Boolean clearMinOrderValue) {
    }

    /** The whole weekly schedule; an empty list means closed every day. */
    @Schema(name = "ShopOpeningHoursRequest")
    public record OpeningHours(@NotNull @Size(max = 28) List<ShopApplicationRequests.@Valid @NotNull Window> openingHours) {
    }

    @Schema(name = "PayoutAccountChangeRequest", description = "Tài khoản ngân hàng mới nhận tiền: tiền khách chuyển khoản (VietQR) và tiền nền tảng chi trả.")
    public record PayoutAccount(
            @Schema(description = "Tên ngân hàng trong danh sách VietQR.") @jakarta.validation.constraints.NotBlank @Size(max = 100)
            @com.bonbon.backend.shared.validation.KnownBank String bankName,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Pattern(regexp = "^\\d{6,19}$", message = "Số tài khoản gồm 6–19 chữ số") String accountNumber,
            @jakarta.validation.constraints.NotBlank @Size(max = 100)
            @com.bonbon.backend.shared.validation.PersonName(message = "Tên chủ tài khoản chỉ gồm chữ cái và khoảng trắng") String accountHolderName) {
    }

    @Schema(name = "AcceptingOrdersRequest")

    public record AcceptingOrders(@NotNull Boolean accepting,
            @io.swagger.v3.oas.annotations.media.Schema(description = "Khi tạm ngưng: số phút (15–480) rồi tự nhận đơn lại; bỏ trống là tạm ngưng đến khi bật lại.")
            @jakarta.validation.constraints.Min(15) @jakarta.validation.constraints.Max(480) Integer pauseMinutes,
            @io.swagger.v3.oas.annotations.media.Schema(description = "Lý do tạm ngưng, tối đa 100 ký tự, ví dụ Quá đông, Hết nguyên liệu.")
            @jakarta.validation.constraints.Size(max = 100) String reason) {
    }

    @Schema(name = "AutoReply", description = "Tin quán tự gửi khi khách nhắn, một lần cho mỗi lượt khách nhắn mà quán chưa trả lời.")
    public record AutoReply(
            @Schema(description = "Bật hay tắt; bỏ trống để giữ nguyên.") Boolean enabled,
            @Schema(description = "Nội dung, 1–1000 ký tự; bỏ trống để giữ nguyên.", example = "Cảm ơn bạn đã nhắn tin, quán sẽ phản hồi sớm nhất có thể!")
            @Size(max = 1000) String message) {
    }
}
