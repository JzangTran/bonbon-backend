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
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = ApiTags.SELLER_EARNINGS, description = "Cách quán nhận tiền: Bonbon giữ tiền khách đã chuyển, đơn xong và hết hạn khiếu nại thì quán rút được. Quán tự bấm rút hoặc chọn để Bonbon tự tạo yêu cầu mỗi ngày hoặc mỗi tuần; Bonbon chuyển khoản vào tài khoản đã nhập ở thông tin cửa hàng.")
@RestController
@RequestMapping("/api/merchant/earnings")
class MerchantPayoutController {

    private final PayoutService payouts;

    MerchantPayoutController(PayoutService payouts) {
        this.payouts = payouts;
    }

    @Operation(operationId = "getMyPayoutSettings", summary = "Cách nhận tiền", description = "Chế độ rút (tự bấm, mỗi ngày hoặc mỗi tuần) và tài khoản nhận tiền.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @GetMapping("/payout-settings")
    @PreAuthorize("hasAuthority('earnings:read')")
    PayoutViews.Settings settings(CurrentPrincipal principal) {
        return payouts.settings(principal);
    }

    @Operation(operationId = "setMyPayoutSettings", summary = "Đặt cách nhận tiền", description = "`ON_REQUEST` quán tự bấm rút; `DAILY` mỗi ngày và `WEEKLY` mỗi thứ Hai Bonbon tự tạo yêu cầu rút toàn bộ số có thể rút.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @PutMapping("/payout-settings")
    @PreAuthorize("hasAuthority('vendor:write')")
    PayoutViews.Settings setSettings(CurrentPrincipal principal, @Valid @RequestBody PayoutViews.SetSettings body) {
        return payouts.setMode(principal, body.mode());
    }

    @Operation(operationId = "requestPayout", summary = "Rút tiền", description = "Yêu cầu Bonbon chuyển khoản số tiền đã hết hạn khiếu nại; bỏ trống `amount` để rút hết. Mỗi lúc chỉ có một yêu cầu chờ xử lý.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @ApiError(status = 409, code = "NO_RECEIVING_ACCOUNT", when = "Quán chưa nhập tài khoản ngân hàng nhận tiền.")
    @ApiError(status = 409, code = "PAYOUT_ALREADY_REQUESTED", when = "Đang có một yêu cầu rút tiền chờ xử lý.")
    @ApiError(status = 409, code = "PAYOUT_EXCEEDS_PAYABLE", when = "Số tiền vượt quá số có thể rút (`payable`) hoặc không có gì để rút.")
    @PostMapping("/payout-requests")
    @PreAuthorize("hasAuthority('vendor:write')")
    @ResponseStatus(HttpStatus.CREATED)
    PayoutViews.Item request(CurrentPrincipal principal, @Valid @RequestBody(required = false) PayoutViews.Request body) {
        return payouts.request(principal, body == null ? null : body.amount());
    }

    @Operation(operationId = "listMyPayoutRequests", summary = "Các lần rút tiền", description = "Mới nhất trước.")
    @ApiError(status = 409, code = "SHOP_NOT_APPROVED", when = "Người gọi chưa có cửa hàng được duyệt.")
    @ApiError(status = 400, code = "INVALID_PAGE", when = "`page` âm hoặc `size` ngoài 1–100.")
    @GetMapping("/payout-requests")
    @PreAuthorize("hasAuthority('earnings:read')")
    PayoutViews.ItemPage mine(CurrentPrincipal principal, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return payouts.mine(principal, page, size);
    }

    @Operation(operationId = "cancelMyPayoutRequest", summary = "Huỷ yêu cầu rút tiền", description = "Chỉ khi còn chờ xử lý.")
    @ApiError(status = 404, code = "PAYOUT_NOT_FOUND", when = "Không có yêu cầu này của quán.")
    @ApiError(status = 409, code = "PAYOUT_NOT_OPEN", when = "Yêu cầu đã được xử lý hoặc đã huỷ.")
    @DeleteMapping("/payout-requests/{id}")
    @PreAuthorize("hasAuthority('vendor:write')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(CurrentPrincipal principal, @PathVariable UUID id) {
        payouts.cancel(principal, id);
    }
}
