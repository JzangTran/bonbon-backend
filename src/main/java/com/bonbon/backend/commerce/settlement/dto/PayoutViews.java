package com.bonbon.backend.commerce.settlement.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** How a shop gets its money from Bonbon: the schedule it chose and the payout requests. */
public final class PayoutViews {

    private PayoutViews() {
    }

    @Schema(name = "PayoutSettings", description = "Cách quán nhận tiền từ Bonbon.")
    public record Settings(
            @Schema(description = "ON_REQUEST: quán tự bấm rút; DAILY: Bonbon tự tạo yêu cầu rút mỗi ngày; WEEKLY: mỗi thứ Hai.") String mode,
            @Schema(description = "Tài khoản ngân hàng nhận tiền (đặt ở thông tin cửa hàng); vắng mặt khi chưa có, lúc đó chưa rút được.") Account account) {
    }

    @Schema(name = "PayoutAccount")
    public record Account(String bankName, String accountNumber, String holderName) {
    }

    @Schema(name = "SetPayoutSettingsRequest")
    public record SetSettings(@NotBlank @Pattern(regexp = "ON_REQUEST|DAILY|WEEKLY", message = "Chế độ phải là ON_REQUEST, DAILY hoặc WEEKLY.") String mode) {
    }

    @Schema(name = "RequestPayoutRequest", description = "Số tiền muốn rút; bỏ trống để rút toàn bộ số có thể rút.")
    public record Request(@Min(1) @Max(1_000_000_000) Long amount) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "PayoutRequest")
    public record Item(UUID id, int amount,
            @Schema(description = "REQUESTED (chờ Bonbon chuyển khoản), PAID hoặc CANCELLED.") String status,
            @Schema(description = "REQUEST (quán bấm rút) hoặc SCHEDULE (Bonbon tự tạo theo lịch).") String source,
            Instant requestedAt, Instant paidAt, String bankReference) {
    }

    @Schema(name = "PayoutRequestPage")
    public record ItemPage(List<Item> items, int page, int size, long total) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "PayoutQueueRow", description = "Một yêu cầu rút tiền trong hàng đợi của quản trị, kèm tài khoản để chuyển.")
    public record QueueRow(UUID id, UUID vendorId, String shopName, int amount, String status, String source, Instant requestedAt, Instant paidAt,
            String bankReference, Account account) {
    }

    @Schema(name = "PayoutQueuePage")
    public record QueuePage(List<QueueRow> items, int page, int size, long total) {
    }

    @Schema(name = "PayPayoutRequest")
    public record Pay(@Schema(description = "Mã giao dịch ngân hàng của lần chuyển khoản, để đối chiếu sao kê.") @NotBlank @Size(max = 100) String bankReference) {
    }
}
