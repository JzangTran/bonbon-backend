package com.bonbon.backend.identity.legal.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the data subject request queue. Every filter left out widens the list; the ones given are combined with AND. */
public record DataRequestFilter(
        @Parameter(description = "Một phần email hoặc tên người yêu cầu, không phân biệt dấu.") String q,
        @Parameter(description = "Loại yêu cầu: `ACCESS`, `CORRECT`, `WITHDRAW`, `RESTRICT`, `OBJECT` hoặc `DELETE`.") String type,
        @Parameter(description = "Phía tài khoản: `CUSTOMER` hoặc `SELLER`.") String audience,
        @Parameter(description = "`true`: chỉ yêu cầu đang mở đã quá hạn trả lời.") Boolean overdue,
        @Parameter(description = "`true`: chỉ yêu cầu đã được gia hạn.") Boolean extended,
        @Parameter(description = "Nhận từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate receivedFrom,
        @Parameter(description = "Nhận đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate receivedTo) {

    public static final DataRequestFilter NONE = new DataRequestFilter(null, null, null, null, null, null, null);
}
