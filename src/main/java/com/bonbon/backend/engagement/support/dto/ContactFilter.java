package com.bonbon.backend.engagement.support.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.format.annotation.DateTimeFormat;

/** The optional filters of the contact request inbox. Every filter left out widens the list; the ones given are combined with AND. */
public record ContactFilter(
        @Parameter(description = "Một phần họ tên, email hoặc nội dung, không phân biệt dấu.") String q,
        @Parameter(description = "Người gửi tự nhận là: `CUSTOMER`, `SELLER` hoặc `OTHER`.") String role,
        @Parameter(description = "Chủ đề: `ORDER`, `ACCOUNT`, `SHOP`, `PAYMENT` hoặc `OTHER`.") String topic,
        @Parameter(description = "Gửi từ ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
        @Parameter(description = "Gửi đến hết ngày, theo giờ Việt Nam.") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo) {

    public static final ContactFilter NONE = new ContactFilter(null, null, null, null, null);
}
