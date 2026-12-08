package com.bonbon.backend.engagement.support.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the report queue. Every filter left out widens the list; the ones given are combined with AND. */
public record ReportFilter(
        @Parameter(description = "Lý do báo cáo: `SPAM`, `OFFENSIVE`, `SCAM_OR_FRAUD`, `INAPPROPRIATE_IMAGE`, `FALSE_INFORMATION` hoặc `OTHER`.") String reasonCode,
        @Parameter(description = "Người báo cáo: `CUSTOMER` hoặc `SELLER`.") String reporterSide,
        @Parameter(description = "`true`: chỉ báo cáo đang mở đã quá thời hạn xử lý.") Boolean overdue,
        @Parameter(description = "`true`: chỉ báo cáo có khiếu nại lại quyết định; `false`: chỉ báo cáo không có.") Boolean contested,
        @Parameter(description = "Gửi từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
        @Parameter(description = "Gửi đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo) {

    public static final ReportFilter NONE = new ReportFilter(null, null, null, null, null, null);
}
