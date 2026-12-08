package com.bonbon.backend.commerce.order.dto;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Requests of a customer placing an order (place-order.md). There are no prices here: the server prices everything. */
public final class OrderRequests {

    private OrderRequests() {
    }

    /**
     * {@code paymentMethod}: {@code COD} (pay at the door), {@code ONLINE} (bank transfer to Bonbon's account, 1.000 to 50.000.000 ₫).
     */
    @Schema(name = "PlaceOrderRequest")
    public record Place(
            @NotNull UUID vendorId,
            @NotNull UUID addressId,
            @NotNull @Pattern(regexp = "COD|ONLINE", message = "Phương thức thanh toán phải là COD hoặc ONLINE.") String paymentMethod,
            @Size(max = 300) String note,
            @NotEmpty @Size(max = 50) List<@Valid @NotNull Line> items,
            @Size(max = 20) String voucherCode) {
    }

    @Schema(name = "PlaceOrderLine")
    public record Line(
            @NotNull UUID menuItemId,
            @NotNull @Min(1) @Max(99) Integer quantity,
            @Size(max = 30) List<@NotNull UUID> optionIds,
            @Size(max = 200) String note) {
    }

    @Schema(name = "CourierPosition", description = "Vị trí điện thoại của người đi giao (WGS84).")
    public record CourierPosition(
            @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }

    @Schema(name = "DeliveryIncidentRequest", description = "Quán báo sự cố khi đang giao.")
    public record DeliveryIncident(
            @NotNull @Pattern(regexp = "VEHICLE|ACCIDENT|TRAFFIC|WEATHER|LOST|OTHER", message = "Lý do không hợp lệ.") String reason,
            @Size(max = 300) String note,
            @Schema(description = "Cần thêm bao nhiêu phút nữa, 5 đến 120.") @NotNull @Min(5) @Max(120) Integer delayMinutes) {
    }

    @Schema(name = "CancelOrderRequest")
    public record Cancel(@Size(max = 300) String reason) {
    }
}
