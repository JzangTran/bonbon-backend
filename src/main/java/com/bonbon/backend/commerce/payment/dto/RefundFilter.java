package com.bonbon.backend.commerce.payment.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the refund queue. Every filter left out widens the list; the ones given are combined with AND. */
public record RefundFilter(
        @Parameter(description = "Số đơn (có hoặc không có #) hoặc một phần tên chủ tài khoản nhận.") String q,
        @Parameter(description = "Cách hoàn: `MANUAL` (quản trị chuyển khoản) hoặc `GATEWAY` (qua cổng thanh toán).") String mode,
        @Parameter(description = "Lý do: `ORDER_CLOSED`, `LATE_PAYMENT` hoặc `CASE_UPHELD`.") String reason,
        @Parameter(description = "Số tiền thấp nhất, đồng.") Integer minAmount,
        @Parameter(description = "Số tiền cao nhất, đồng.") Integer maxAmount,
        @Parameter(description = "Tạo từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
        @Parameter(description = "Tạo đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo) {

    public static final RefundFilter NONE = new RefundFilter(null, null, null, null, null, null, null);
}
