package com.bonbon.backend.commerce.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class ReviewRequests {

    private ReviewRequests() {
    }

    @Schema(name = "ReviewRequest")
    public record Write(
            @Schema(description = "Số sao, 1–5.", example = "5") @Min(1) @Max(5) int rating,
            @Schema(description = "Nhận xét, tối đa 1000 ký tự; có thể bỏ trống.") @Size(max = 1000) String comment,
            @Schema(description = "Ảnh đã tải lên bằng `uploadReviewPhoto`, tối đa 5, theo thứ tự hiển thị. Khi sửa: bỏ trường này để giữ ảnh cũ, gửi danh sách rỗng để xoá hết.")
            @Size(max = 5, message = "Tối đa 5 ảnh.") java.util.List<@jakarta.validation.constraints.NotBlank @Size(max = 300) String> photoKeys) {
    }

    @Schema(name = "ReviewModerationRequest")
    public record Hide(@Schema(description = "Lý do ẩn, bắt buộc (ghi vào nhật ký kiểm toán).") @NotBlank @Size(max = 300) String reason) {
    }
}
