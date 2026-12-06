package com.bonbon.backend.identity.authentication.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code captchaToken} is needed only after repeated failures (the response says CAPTCHA_REQUIRED). {@code role} picks the customer or
 * the seller account of the email; the apps always send it, and without it the password decides (ROLE_REQUIRED when it opens both).
 */
public record LoginRequest(@NotBlank @Size(max = 255) String email, @NotBlank @Size(max = 100) String password,
        @Size(max = 4096) String captchaToken,
        @io.swagger.v3.oas.annotations.media.Schema(description = "CUSTOMER, SELLER hoặc ADMIN: tài khoản nào của email này. Ứng dụng khách gửi CUSTOMER, trang người bán gửi SELLER, trang quản trị gửi ADMIN.") com.bonbon.backend.identity.authentication.models.Role role) {
}
