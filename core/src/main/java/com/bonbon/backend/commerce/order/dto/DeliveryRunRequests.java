package com.bonbon.backend.commerce.order.dto;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class DeliveryRunRequests {

    private DeliveryRunRequests() {
    }

    @Schema(name = "DeliveryRunStopsRequest", description = "Các đơn của chuyến. Khi tạo chuyến, bỏ `ordered` để hệ thống tự xếp theo đường gần nhất; có `ordered=true` thì giữ đúng thứ tự gửi.")
    public record Stops(
            @NotEmpty @Size(max = 30) List<UUID> orderIds,
            @Schema(description = "`true`: giữ đúng thứ tự `orderIds` (người bán tự kéo).") Boolean ordered,
            @Schema(description = "Người bán đã đọc cảnh báo (điểm sát giờ hoặc sẽ trễ) và vẫn muốn gom.") Boolean acknowledgeRisk) {
    }

    @Schema(name = "DeliveryRunCourierRequest")
    public record Courier(@NotNull Double lat, @NotNull Double lng) {
    }
}
