package com.bonbon.backend.commerce.settlement.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the per-shop settlement table. Every filter left out widens the list; the ones given are combined with AND. */
public record SettlementFilter(
        @Parameter(description = "Số dư tuyệt đối thấp nhất, đồng: bỏ qua các quán gần như cân bằng.") Long minAmount,
        @Parameter(description = "Số đơn đã ghi sổ thấp nhất.") Integer minOrders,
        @Parameter(description = "Chỉ quán chưa được chi trả lần nào, hoặc lần chi trả gần nhất đã quá số ngày này.") Integer noPayoutDays) {

    public static final SettlementFilter NONE = new SettlementFilter(null, null, null);
}
