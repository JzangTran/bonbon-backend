package com.bonbon.backend.identity.authentication.dto;

import com.bonbon.backend.identity.authentication.models.Role;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the account-link endpoints. */
public final class AccountLinkDtos {

    private AccountLinkDtos() {
    }

    /** Proof of owning the other account: its password, or a Google ID token already used to sign in to it. */
    @Schema(name = "AccountLinkRequest")
    public record Link(
            @Schema(description = "Mật khẩu của tài khoản kia (cùng email). Bỏ trống khi dùng `googleToken`.") @Size(max = 100) String password,
            @Schema(description = "ID token Google đã dùng để đăng nhập tài khoản kia.") @Size(max = 4096) String googleToken,
            @Size(max = 4096) String captchaToken) {
    }

    @Schema(name = "AccountLinkStatus")
    public record Status(
            @Schema(description = "Đã liên kết với tài khoản kia hay chưa.") boolean linked,
            @Schema(description = "Loại tài khoản kia: CUSTOMER khi đang ở tài khoản bán hàng và ngược lại.") Role otherRole,
            @Schema(description = "Email đang có tài khoản loại kia, đã liên kết hay chưa.") boolean otherAccountExists,
            @Schema(description = "Email của tài khoản đã liên kết; rỗng khi chưa liên kết.") String linkedEmail) {
    }
}
