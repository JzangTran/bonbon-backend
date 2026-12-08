package com.bonbon.backend.commerce.order.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the review moderation list. Every filter left out widens the list; the ones given are combined with AND. */
public record ReviewFilter(
        @Parameter(description = "Số sao thấp nhất, 1–5.") Integer minRating,
        @Parameter(description = "`true`: chỉ đánh giá quán đã phản hồi; `false`: chỉ đánh giá chưa phản hồi.") Boolean replied,
        @Parameter(description = "`true`: chỉ đánh giá có lời nhận xét; `false`: chỉ đánh giá chỉ có số sao.") Boolean withComment,
        @Parameter(description = "Một phần lời nhận xét hoặc tên người đánh giá, không phân biệt dấu.") String q,
        @Parameter(description = "Viết từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
        @Parameter(description = "Viết đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo) {

    public static final ReviewFilter NONE = new ReviewFilter(null, null, null, null, null, null);
}
