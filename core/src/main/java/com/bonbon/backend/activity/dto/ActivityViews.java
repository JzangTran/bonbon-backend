package com.bonbon.backend.activity.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public final class ActivityViews {

    private ActivityViews() {
    }

    @Schema(name = "ActivityReceipt", description = "Số sự kiện đã lưu và số bị bỏ (thiếu trường bắt buộc của loại đó, hoặc cũ hơn 3 ngày). App không gửi lại các sự kiện bị bỏ.")
    public record Receipt(int accepted, int dropped) {
    }

    @Schema(name = "ActivityCleared")
    public record Cleared(@Schema(description = "Số sự kiện đã xoá.") int deleted) {
    }
}
