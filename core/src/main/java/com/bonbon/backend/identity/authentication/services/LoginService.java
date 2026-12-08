package com.bonbon.backend.identity.authentication.services;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.dto.LoginResponse;
import com.bonbon.backend.identity.authentication.dto.TokenResponse;
import com.bonbon.backend.identity.authentication.dto.UserSummary;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CaptchaVerifier;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer and seller sign-in (flows/authentication/login-email-password.md). One email may hold a customer account and a seller
 * account with passwords of their own; the request names which one, and a session switches only to a linked account
 * (flows/authentication/link-accounts.md). Admins sign in elsewhere.
 */
@Service
public class LoginService {

    private static final Set<Role> APP_ROLES = EnumSet.of(Role.CUSTOMER, Role.SELLER);

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final LoginAttemptGuard guard;
    private final CaptchaVerifier captcha;
    private final TokenService tokens;
    private final AccountLinkStore links;
    private final com.bonbon.backend.identity.authentication.services.AccountLifecycle lifecycle;

    LoginService(UserRepository users, PasswordEncoder passwords, LoginAttemptGuard guard, CaptchaVerifier captcha,
            TokenService tokens, AccountLinkStore links, com.bonbon.backend.identity.authentication.services.AccountLifecycle lifecycle) {
        this.users = users;
        this.passwords = passwords;
        this.guard = guard;
        this.captcha = captcha;
        this.tokens = tokens;
        this.links = links;
        this.lifecycle = lifecycle;
    }

    @Transactional
    public LoginResponse login(String email, String password, String captchaToken, String ip, Role role) {
        if (role != null && !APP_ROLES.contains(role)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Chỉ đăng nhập được tài khoản khách hàng hoặc bán hàng ở đây.");
        }
        User user = authenticate(email, password, captchaToken, ip, role == null ? APP_ROLES : EnumSet.of(role));
        return complete(user, Instant.now());
    }

    /** Ends any successful sign-in of a customer or seller account: tokens for that account's role. */
    LoginResponse complete(User user, Instant authTime) {
        // Signing in during the grace period of a deletion cancels it (delete-account.md step 4).
        boolean restored = lifecycle.restoreIfPending(user.getId());
        Role role = user.getAccountType();
        if (!APP_ROLES.contains(role)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ROLE_NOT_HELD", "Tài khoản không có vai trò này.");
        }
        return LoginResponse.signedIn(TokenResponse.of(tokens.issue(user, role, authTime)), links.summary(user, role), restored);
    }

    /**
     * Issues tokens for the linked account holding {@code role} (or this account again when it is its own role); the current
     * session is left alone. The linked account signs in with the same authentication time.
     */
    @Transactional
    public LoginResponse switchRole(Jwt current, Role role) {
        CurrentPrincipal principal = CurrentPrincipal.from(current);
        User me = users.findById(principal.id()).orElseThrow();
        User target = me.getAccountType() == role ? me : links.linkedUser(me.getId())
                .filter(other -> other.getAccountType() == role)
                .orElseThrow(() -> new BusinessException(HttpStatus.FORBIDDEN, "ACCOUNT_NOT_LINKED",
                        "Tài khoản này chưa liên kết với tài khoản " + AccountLinkService.label(role) + "."));
        if (!APP_ROLES.contains(role) || !target.isEmailVerified()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ROLE_NOT_HELD", "Tài khoản không có vai trò này.");
        }
        Object claim = current.getClaims().get(CurrentPrincipal.CLAIM_AUTH_TIME);
        Instant authTime = claim instanceof Number n ? Instant.ofEpochSecond(n.longValue())
                : claim instanceof Instant i ? i : Instant.now();
        lifecycle.restoreIfPending(target.getId());
        return LoginResponse.signedIn(TokenResponse.of(tokens.issue(target, role, authTime)), links.summary(target, role));
    }

    /**
     * Shared password check behind the brute-force guard, over the accounts of this email holding one of {@code allowedRoles}.
     * Unknown email, wrong password, a role outside {@code allowedRoles} and an account without a password all give the same
     * answer. When the password opens two accounts (both set to the same password) the caller has to name the role.
     */
    public User authenticate(String email, String password, String captchaToken, String ip, Set<Role> allowedRoles) {
        String normalized = email.trim();
        if (guard.requiresCaptcha(normalized, ip) && !captcha.isValid(captchaToken, ip)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "CAPTCHA_REQUIRED",
                    "Vui lòng xác nhận bạn không phải robot.");
        }
        List<User> matched = users.findAllByEmail(normalized).stream()
                .filter(u -> u.getRoles().stream().anyMatch(allowedRoles::contains))
                .filter(User::hasPassword)
                .filter(u -> passwords.matches(password, u.getPasswordHash()))
                .toList();
        if (matched.isEmpty()) {
            guard.recordFailure(normalized, ip);
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email hoặc mật khẩu không đúng.");
        }
        guard.recordSuccess(normalized, ip);
        if (matched.size() > 1) {
            throw new BusinessException(HttpStatus.CONFLICT, "ROLE_REQUIRED",
                    "Email này có cả tài khoản khách hàng và tài khoản bán hàng. Hãy chọn tài khoản muốn đăng nhập.")
                    .withProperty("roles", matched.stream().map(u -> u.getAccountType().name()).sorted().toList());
        }
        User user = matched.get(0);
        if (!user.isEmailVerified()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED",
                    "Email chưa được xác thực. Hãy mở liên kết trong email hoặc yêu cầu gửi lại.");
        }
        return user;
    }
}
