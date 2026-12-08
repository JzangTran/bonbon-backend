package com.bonbon.backend.activity.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.bonbon.backend.activity.models.EventType;
import com.bonbon.backend.activity.models.Surface;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class ActivityRequests {

    private ActivityRequests() {
    }

    @Schema(name = "ActivityBatch", description = "Các sự kiện app gom lại rồi gửi một lần (khi đủ 20 sự kiện, sau 30 giây, hoặc khi app xuống nền).")
    public record Batch(
            @Schema(description = "Id ngẫu nhiên app tạo khi cài đặt, giữ nguyên giữa các lần mở. Không phải id phần cứng.") @NotNull UUID deviceId,
            @Schema(description = "Id phiên, app tạo mới khi mở lại sau hơn 30 phút ở nền.") @NotNull UUID sessionId,
            @NotEmpty @Size(max = 50) List<@Valid @NotNull Event> events) {
    }

    @Schema(name = "ActivityEvent", description = "Một sự kiện. Trường nào cần tuỳ theo `type` (xem mô tả endpoint); trường không thuộc loại đó bị bỏ qua.")
    public record Event(
            @NotNull EventType type,
            @Schema(description = "Thời điểm xảy ra trên điện thoại. Cũ hơn 3 ngày thì bị bỏ, ở tương lai thì lấy giờ server.") @NotNull Instant at,
            @Schema(description = "Màn hình nơi sự kiện xảy ra.") Surface surface,
            UUID shopId,
            UUID dishId,
            UUID categoryId,
            @Schema(description = "SEARCH: từ khoá đã gõ.") @Size(max = 100) String query,
            @Schema(description = "SEARCH: số kết quả trả về.") @Min(0) Integer resultCount,
            @Schema(description = "CART_ADD, CART_REMOVE: số phần.") @Min(1) @Max(99) Integer quantity,
            @Schema(description = "SHOP_VIEW, DISH_VIEW: vị trí (từ 0) trong danh sách nơi khách bấm vào.") @Min(0) @Max(10_000) Integer position,
            @Schema(description = "IMPRESSION: những gì hiện trên màn hình, theo thứ tự.") @Size(max = 50) List<@Valid @NotNull Item> items,
            @Schema(description = "Toạ độ danh sách đang hiển thị cho (điểm giao). Server làm tròn còn khoảng 100 m.") @DecimalMin("-90") @DecimalMax("90") Double lat,
            @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }

    @Schema(name = "ActivityItem")
    public record Item(@NotNull UUID shopId, UUID dishId, @NotNull @Min(0) @Max(10_000) Integer position) {
    }
}
