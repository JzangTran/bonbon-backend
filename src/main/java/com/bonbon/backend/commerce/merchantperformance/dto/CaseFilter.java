package com.bonbon.backend.commerce.merchantperformance.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the order case queue. Every filter left out widens the list; the ones given are combined with AND. */
public record CaseFilter(
        @Parameter(description = "Số đơn (có hoặc không có #) hoặc một phần tên khách.") String q,
        @Parameter(description = "Mở từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate openedFrom,
        @Parameter(description = "Mở đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate openedTo,
        @Parameter(description = "Số tiền hoàn thấp nhất, đồng.") Integer minRefund,
        @Parameter(description = "Số tiền hoàn cao nhất, đồng.") Integer maxRefund,
        @Parameter(description = "Câu trả lời của quán: `ACCEPTED`, `DISPUTED` hoặc `NONE` (chưa trả lời).") String shopResponse,
        @Parameter(description = "`true`: chỉ khiếu nại quán chưa trả lời mà đã quá hạn trả lời.") Boolean shopOverdue) {

    public static final CaseFilter NONE = new CaseFilter(null, null, null, null, null, null, null);
}
