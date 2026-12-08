package com.bonbon.backend.identity.authentication.controller;

import com.bonbon.backend.identity.authentication.dto.AccountLinkDtos;
import com.bonbon.backend.identity.authentication.services.AccountLinkService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.web.ClientContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Linking the customer account and the seller account of one person; the /api/auth/** paths are public, so each checks the session. */
@Tag(name = ApiTags.LOGIN)
@RestController
@RequestMapping("/api/auth/link")
class AccountLinkController {

    private final AccountLinkService links;

    AccountLinkController(AccountLinkService links) {
        this.links = links;
    }

    @Operation(operationId = "getAccountLink", summary = "Trạng thái liên kết tài khoản", description = "Tài khoản đang đăng nhập đã liên kết với tài khoản loại kia (khách hàng hoặc bán hàng) chưa, và email này đã có tài khoản loại kia chưa.")
    @ApiError(status = 401, code = "UNAUTHENTICATED", when = "Cần đăng nhập.")
    @ApiError(status = 403, code = "FORBIDDEN", when = "Không phải tài khoản khách hàng hay tài khoản bán hàng.")
    @GetMapping
    AccountLinkDtos.Status status(@AuthenticationPrincipal Jwt jwt) {
        return links.status(principal(jwt));
    }

    @Operation(operationId = "linkAccount", summary = "Liên kết với tài khoản kia", description = "Liên kết tài khoản đang đăng nhập với tài khoản loại kia của cùng email, bằng mật khẩu của tài khoản kia hoặc ID token Google đã dùng để đăng nhập tài khoản đó. Sau khi liên kết, `switch-role` chuyển qua lại mà không cần đăng nhập lại. Hai tài khoản vẫn giữ mật khẩu riêng.")
    @ApiError(status = 401, code = "UNAUTHENTICATED", when = "Cần đăng nhập.")
    @ApiError(status = 401, code = "INVALID_CREDENTIALS", when = "Mật khẩu của tài khoản kia không đúng.")
    @ApiError(status = 400, code = "CAPTCHA_REQUIRED", when = "Sai nhiều lần liên tiếp: gửi lại kèm `captchaToken`.")
    @ApiError(status = 400, code = "PROOF_REQUIRED", when = "Thiếu cả mật khẩu và ID token Google.")
    @ApiError(status = 401, code = "INVALID_OAUTH_TOKEN", when = "ID token Google không hợp lệ.")
    @ApiError(status = 403, code = "EMAIL_NOT_VERIFIED", when = "Tài khoản kia chưa xác thực email.")
    @ApiError(status = 404, code = "OTHER_ACCOUNT_NOT_FOUND", when = "Email này chưa có tài khoản loại kia.")
    @ApiError(status = 409, code = "ALREADY_LINKED", when = "Một trong hai tài khoản đã được liên kết.")
    @PostMapping
    AccountLinkDtos.Status link(@Valid @RequestBody AccountLinkDtos.Link request, @AuthenticationPrincipal Jwt jwt, HttpServletRequest http) {
        return links.link(principal(jwt), request, ClientContext.from(http).ip());
    }

    @Operation(operationId = "unlinkAccount", summary = "Huỷ liên kết tài khoản", description = "Bỏ liên kết giữa hai tài khoản; mỗi tài khoản vẫn đăng nhập được bằng mật khẩu riêng. Không có liên kết thì không làm gì.")
    @ApiError(status = 401, code = "UNAUTHENTICATED", when = "Cần đăng nhập.")
    @DeleteMapping
    AccountLinkDtos.Status unlink(@AuthenticationPrincipal Jwt jwt) {
        CurrentPrincipal caller = principal(jwt);
        links.unlink(caller);
        return links.status(caller);
    }

    private static CurrentPrincipal principal(Jwt jwt) {
        if (jwt == null) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Vui lòng đăng nhập.");
        }
        return CurrentPrincipal.from(jwt);
    }
}
