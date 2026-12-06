package com.bonbon.backend.engagement.support.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the support ticket inbox. Every filter left out widens the list; the ones given are combined with AND. */
public record TicketFilter(
        @Parameter(description = "Một phần tiêu đề, hoặc số đơn liên quan (có hoặc không có #).") String q,
        @Parameter(description = "Người gửi: `CUSTOMER` hoặc `SHOP`.") String audience,
        @Parameter(description = "`true`: chỉ phiếu gắn với một đơn; `false`: chỉ phiếu không gắn đơn.") Boolean withOrder,
        @Parameter(description = "Chỉ phiếu không có cập nhật nào trong số giờ này trở lên.") Integer waitingHours,
        @Parameter(description = "Tạo từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
        @Parameter(description = "Tạo đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo) {

    public static final TicketFilter NONE = new TicketFilter(null, null, null, null, null, null);
}
