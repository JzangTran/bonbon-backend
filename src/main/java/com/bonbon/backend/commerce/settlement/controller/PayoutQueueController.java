package com.bonbon.backend.commerce.settlement.controller;

import java.util.UUID;

import com.bonbon.backend.commerce.settlement.dto.PayoutViews;
import com.bonbon.backend.commerce.settlement.services.PayoutService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.ADMIN_SETTLEMENT, description = "Hàng đợi yêu cầu rút tiền của các quán: xem tài khoản nhận, chuyển khoản rồi ghi nhận để sổ cái tự ghi khoản chi trả.")
@RestController
@RequestMapping("/api/settlement/payout-requests")
class PayoutQueueController {

    private final PayoutService payouts;

    PayoutQueueController(PayoutService payouts) {
        this.payouts = payouts;
    }

    @Operation(operationId = "listPayoutRequests", summary = "Hàng đợi rút tiền", description = "Mặc định các yêu cầu chờ xử lý (`REQUESTED`), cũ nhất trước; `status=PAID`, `CANCELLED` hoặc `ALL` xem các nhóm khác.")
    @ApiError(status = 400, code = "INVALID_PAGE", when = "`page` âm hoặc `size` ngoài 1–100.")
    @GetMapping
    @PreAuthorize("hasAuthority('settlement:read')")
    PayoutViews.QueuePage queue(@RequestParam(defaultValue = "REQUESTED") String status, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return payouts.queue(status, page, size);
    }

    @Operation(operationId = "payPayoutRequest", summary = "Đã chuyển tiền cho quán", description = "Ghi nhận khoản chuyển khoản (mã giao dịch ngân hàng): sổ cái của quán ghi khoản chi trả và yêu cầu chuyển sang `PAID`.")
    @ApiError(status = 404, code = "PAYOUT_NOT_FOUND", when = "Không có yêu cầu này.")
    @ApiError(status = 409, code = "PAYOUT_NOT_OPEN", when = "Yêu cầu đã được xử lý hoặc đã huỷ.")
    @ApiError(status = 409, code = "PAYOUT_EXCEEDS_PAYABLE", when = "Số tiền của yêu cầu vượt quá số có thể trả hiện giờ (ví dụ có khiếu nại mới mở).")
    @PostMapping("/{id}/pay")
    @PreAuthorize("hasAuthority('settlement:write')")
    PayoutViews.QueueRow pay(CurrentPrincipal principal, @PathVariable UUID id, @Valid @RequestBody PayoutViews.Pay body) {
        return payouts.pay(principal, id, body.bankReference());
    }
}
