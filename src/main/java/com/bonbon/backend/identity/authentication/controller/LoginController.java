package com.bonbon.backend.identity.authentication.controller;

import com.bonbon.backend.identity.authentication.services.AdminAccountService;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.models.IssuedSession;
import com.bonbon.backend.identity.authentication.dto.UserSummary;
import com.bonbon.backend.identity.authentication.dto.TokenResponse;
import java.util.Set;
import com.bonbon.backend.identity.authentication.dto.LoginRequest;
import com.bonbon.backend.identity.authentication.dto.LoginResponse;
import com.bonbon.backend.identity.authentication.dto.OAuthLoginRequest;
import com.bonbon.backend.identity.authentication.dto.RoleRequest;
import com.bonbon.backend.identity.authentication.services.LoginService;
import com.bonbon.backend.identity.authentication.services.OAuthLoginService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.web.ClientContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = ApiTags.LOGIN, description = "Đăng nhập bằng email/mật khẩu hoặc Google và chuyển sang tài khoản đã liên kết. Một email có thể có tài khoản khách hàng và tài khoản bán hàng riêng, mỗi tài khoản một mật khẩu; mỗi phiên là một tài khoản.")
@RestController
@RequestMapping("/api/auth")
class LoginController {

    private final LoginService login;
    private final OAuthLoginService oauth;
    private final AdminAccountService admins;

    LoginController(LoginService login, OAuthLoginService oauth, AdminAccountService admins) {
        this.login = login;
        this.oauth = oauth;
        this.admins = admins;
    }

    @Operation(operationId = "login", summary = "Đăng nhập bằng email", description = "Gửi `role` để chọn tài khoản khách hàng (CUSTOMER), tài khoản bán hàng (SELLER) hay tài khoản quản trị (ADMIN, tách riêng, không dùng chung email với hai loại kia) của email. Không gửi `role` thì mật khẩu quyết định tài khoản; nếu mật khẩu mở được cả hai thì trả ROLE_REQUIRED. Sai mật khẩu nhiều lần thì phải kèm `captchaToken`.")
    @ApiError(status = 401, code = "INVALID_CREDENTIALS", when = "Email hoặc mật khẩu không đúng.")
    @ApiError(status = 400, code = "CAPTCHA_REQUIRED", when = "Sai nhiều lần liên tiếp: gửi lại kèm `captchaToken` (reCAPTCHA).")
    @ApiError(status = 403, code = "EMAIL_NOT_VERIFIED", when = "Email chưa được xác thực; có thể gửi lại thư xác thực.")
    @ApiError(status = 409, code = "ROLE_REQUIRED", when = "Không gửi `role` và mật khẩu mở được cả hai tài khoản của email; gửi lại kèm `role`. Có `roles`.")
    @ApiError(status = 400, code = "INVALID_ROLE", when = "`role` không phải CUSTOMER, SELLER hay ADMIN.")
    @PostMapping("/login")
    LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        String ip = ClientContext.from(http).ip();
        if (request.role() == Role.ADMIN) {
            IssuedSession s = admins.signIn(request.email(), request.password(), request.captchaToken(), ip);
            UserSummary user = new UserSummary(s.userId(), s.email(), s.name(), Role.ADMIN, Set.of(Role.ADMIN));
            TokenResponse tokens = new TokenResponse(s.accessToken(), s.refreshToken(), "Bearer", s.expiresIn(), Role.ADMIN, null);
            return LoginResponse.signedIn(tokens, user);
        }
        return login.login(request.email(), request.password(), request.captchaToken(), ip, request.role());
    }

    /**
     * Sign in with a Google ID token. 409 OAUTH_SIGNUP_REQUIRED asks for role and consent (new identity);
     * 409 ACCOUNT_EXISTS_LINK_REQUIRED with linkMethod PASSWORD asks for the existing account password.
     */
    @Operation(operationId = "loginWithGoogle", summary = "Đăng nhập bằng Google", description = "Gửi ID token của Google kèm `role` (CUSTOMER hoặc SELLER) để chọn tài khoản của email; một tài khoản Google đăng nhập được cả hai tài khoản. Không gửi `role` mà email có cả hai thì trả ROLE_REQUIRED. Email chưa có tài khoản loại đó thì cần thêm vai trò và văn bản đã đồng ý để tạo tài khoản. Email đã có tài khoản bằng mật khẩu và đã xác thực thì cần mật khẩu đó để liên kết (không bao giờ liên kết ngầm). Email có tài khoản nhưng chưa từng xác thực thì Google được coi là bằng chứng sở hữu: email thành đã xác thực, mật khẩu cũ bị xóa (có thể do người khác đặt trước), Google được liên kết và người dùng đăng nhập luôn; đặt lại mật khẩu bằng \"Quên mật khẩu\" nếu muốn dùng.")
    @ApiError(status = 401, code = "INVALID_OAUTH_TOKEN", when = "ID token không hợp lệ hoặc không dành cho bonbon.")
    @ApiError(status = 400, code = "OAUTH_EMAIL_UNVERIFIED", when = "Google chưa xác thực email này.")
    @ApiError(status = 400, code = "PROVIDER_NOT_SUPPORTED", when = "Đăng nhập Google chưa được bật trên máy chủ này.")
    @ApiError(status = 400, code = "ROLE_NOT_SELF_REGISTERABLE", when = "Vai trò này không tự đăng ký được.")
    @ApiError(status = 409, code = "OAUTH_SIGNUP_REQUIRED", when = "Chưa có tài khoản cho email này: chọn vai trò và đồng ý điều khoản rồi gửi lại; có `email`, `name`.")
    @ApiError(status = 409, code = "ACCOUNT_EXISTS_LINK_REQUIRED", when = "Email đã có tài khoản: `linkMethod` cho biết cần làm gì (`PASSWORD`: nhập mật khẩu rồi gửi lại; `SIGN_IN_FIRST`: đăng nhập bằng phương thức cũ rồi liên kết).")
    @ApiError(status = 409, code = "EMAIL_ALREADY_REGISTERED", when = "Email vừa được đăng ký bởi yêu cầu khác; thử lại.")
    @ApiError(status = 409, code = "ROLE_REQUIRED", when = "Không gửi `role` mà email có cả tài khoản khách hàng và bán hàng; gửi lại kèm `role`. Có `roles`.")
    @ApiError(status = 401, code = "INVALID_CREDENTIALS", when = "Mật khẩu để liên kết không đúng.")
    @ApiError(status = 400, code = "CAPTCHA_REQUIRED", when = "Sai nhiều lần liên tiếp: gửi lại kèm `captchaToken` (reCAPTCHA).")
    @ApiError(status = 400, code = "CONSENT_REQUIRED", when = "Chưa đồng ý đủ các văn bản bắt buộc (điều khoản của vai trò và chính sách bảo mật).")
    @ApiError(status = 409, code = "LEGAL_DOCUMENTS_CHANGED", when = "Văn bản vừa có phiên bản mới; tải lại và đồng ý lại.")
    @PostMapping("/login/oauth")
    LoginResponse loginWithProvider(@Valid @RequestBody OAuthLoginRequest request, HttpServletRequest http) {
        return oauth.login(request, ClientContext.from(http));
    }

    /** Needs a signed-in session (the /api/auth/** paths are public, so the check is explicit here). */
    @Operation(operationId = "switchRole", summary = "Chuyển sang tài khoản đã liên kết", description = "Chuyển giữa tài khoản khách hàng và tài khoản bán hàng đã liên kết mà không cần đăng nhập lại; nhận cặp token mới của tài khoản kia. Phiên hiện tại vẫn giữ nguyên.")
    @ApiError(status = 401, code = "UNAUTHENTICATED", when = "Cần đăng nhập.")
    @ApiError(status = 403, code = "ACCOUNT_NOT_LINKED", when = "Chưa liên kết với tài khoản có vai trò này.")
    @ApiError(status = 403, code = "ROLE_NOT_HELD", when = "Vai trò không chuyển được (không phải CUSTOMER hay SELLER, hoặc tài khoản kia chưa xác thực email).")
    @PostMapping("/switch-role")
    LoginResponse switchRole(@Valid @RequestBody RoleRequest request, @AuthenticationPrincipal Jwt jwt) {
        if (jwt == null) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Vui lòng đăng nhập.");
        }
        return login.switchRole(jwt, request.role());
    }
}
