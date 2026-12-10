package com.bonbon.backend.engagement.support.dto;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The reasons offered when reporting content, kept by the admins; "Khác" (`OTHER`) is always offered last and needs a note. */
public final class ReportReasonDtos {

    private ReportReasonDtos() {
    }

    @Schema(name = "ReportReasonOption", description = "Một lý do người dùng chọn khi báo cáo.")
    public record Option(String code, String label,
            @Schema(description = "true với `OTHER` (Khác): bắt buộc ghi chú.") boolean needsNote) {
    }

    @Schema(name = "ReportReason", description = "Một lý do báo cáo, như quản trị viên thấy.")
    public record Reason(String code, String label,
            @Schema(description = "Loại nội dung dùng lý do này: `SHOP`, `MESSAGE`, `REVIEW`, `REVIEW_RESPONSE`.") List<String> appliesTo,
            int position, boolean active, Instant createdAt, Instant updatedAt) {
    }

    @Schema(name = "ReportReasonCreateRequest")
    public record Create(
            @Schema(description = "Mã viết hoa, ví dụ `HATE_SPEECH`; không được là `OTHER`.") @NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,39}$", message = "Mã chỉ gồm chữ in hoa, số và dấu gạch dưới, 2–40 ký tự.") String code,
            @NotBlank @Size(max = 120) String label,
            @NotEmpty List<@Pattern(regexp = ReportDtos.TARGETS, message = "Loại nội dung không hợp lệ.") String> appliesTo,
            @Schema(description = "Thứ tự hiển thị, nhỏ trước.") @Min(0) @Max(1000) Integer position) {
    }

    @Schema(name = "ReportReasonUpdateRequest", description = "Trường bỏ trống giữ nguyên. Lý do đã tắt vẫn đúng với các báo cáo cũ.")
    public record Update(
            @Size(min = 1, max = 120) String label,
            @Size(min = 1) List<@Pattern(regexp = ReportDtos.TARGETS, message = "Loại nội dung không hợp lệ.") String> appliesTo,
            @Min(0) @Max(1000) Integer position,
            Boolean active) {
    }
}
