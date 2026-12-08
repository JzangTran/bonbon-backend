package com.bonbon.backend.commerce.payment.controller;

import com.bonbon.backend.commerce.payment.dto.SepayViews;
import com.bonbon.backend.commerce.payment.services.SepayService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The webhook SePay calls for each transaction on Bonbon's bank account. */
@RestController
class SepayController {

    private final SepayService sepay;

    SepayController(SepayService sepay) {
        this.sepay = sepay;
    }

    @Tag(name = ApiTags.PAYMENT_WEBHOOK)
    @Operation(operationId = "sepayWebhook", summary = "SePay báo có giao dịch",
            description = "SePay gọi máy chủ với máy chủ, header `Authorization: Apikey <khoá>`. Nội dung có `BONBON<số đơn>` và đủ tiền thì đơn đó được ghi nhận đã thanh toán và chuyển sang chờ quán; Bonbon giữ tiền cho đến khi đơn xong và hết hạn khiếu nại.")
    @ApiError(status = 401, code = "SEPAY_UNAUTHORIZED", when = "Thiếu hoặc sai khoá.")
    @ApiError(status = 400, code = "SEPAY_PAYLOAD_INVALID", when = "Thiếu `id` hoặc `transferAmount`.")
    @ApiError(status = 503, code = "PAYMENTS_NOT_CONFIGURED", when = "Máy chủ chưa đặt khoá webhook.")
    @PostMapping("/api/payments/sepay")
    SepayViews.Ack webhook(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody(required = false) SepayViews.Webhook body) {
        return sepay.receive(authorization, body);
    }
}
