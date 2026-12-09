package com.bonbon.backend.commerce.grouporder.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Requests of the group cart (group-order.md). Prices are never sent: the server prices everything. */
public final class GroupCartRequests {

    private GroupCartRequests() {
    }

    @Schema(name = "CreateGroupCartRequest")
    public record Create(@NotNull UUID vendorId,
            @Schema(description = "Giờ chốt giỏ; bỏ trống là không hạn, người tạo tự chốt.") Instant closesAt) {
    }

    @Schema(name = "JoinGroupCartRequest")
    public record Join(@NotBlank @Size(max = 12) String code) {
    }

    @Schema(name = "GroupCartItemRequest")
    public record Item(@NotNull UUID menuItemId, @NotNull @Min(1) @Max(99) Integer quantity,
            @Size(max = 30) List<@NotNull UUID> optionIds, @Size(max = 200) String note) {
    }

    @Schema(name = "GroupCartDeadlineRequest")
    public record Deadline(@Schema(description = "Giờ chốt mới; `null` là bỏ hạn.") Instant closesAt) {
    }

    @Schema(name = "PlaceGroupOrderRequest", description = "Như đặt đơn thường, trừ phần món (lấy từ giỏ).")
    public record Place(@NotNull UUID addressId,
            @NotNull @Pattern(regexp = "COD|ONLINE", message = "Phương thức thanh toán phải là COD hoặc ONLINE.") String paymentMethod,
            @Size(max = 300) String note, @Size(max = 20) String voucherCode) {
    }
}
