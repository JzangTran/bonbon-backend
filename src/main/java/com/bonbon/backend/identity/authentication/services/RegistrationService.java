package com.bonbon.backend.identity.authentication.services;

import com.bonbon.backend.shared.validation.PasswordPolicy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.dto.RegisterRequest;
import com.bonbon.backend.identity.authentication.dto.RegisterResponse;
import com.bonbon.backend.identity.authentication.dto.TokenResponse;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import com.bonbon.backend.shared.security.CaptchaVerifier;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.settings.SystemSettingsService;
import com.bonbon.backend.shared.web.ClientContext;
import com.bonbon.backend.identity.legal.models.DocumentType;
import com.bonbon.backend.identity.legal.services.LegalConsentService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Register a customer or a seller account (flows/authentication/register-customer.md). Each role is an account of its own with its
 * own password, so one email may register both. Registering the other role from a signed-in session creates that account already
 * verified and linked to the session's account (flows/authentication/link-accounts.md).
 */
@Service
public class RegistrationService {

    private static final String PRINCIPAL_TYPE = "USER";

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final LegalConsentService legal;
    private final EmailVerificationService verification;
    private final LoginAttemptGuard guard;
    private final CaptchaVerifier captcha;
    private final RateLimiter rateLimiter;
    private final SystemSettingsService settings;
    private final TokenService tokens;
    private final AccountLinkStore links;

    RegistrationService(UserRepository users, PasswordEncoder passwords, LegalConsentService legal,
            EmailVerificationService verification, LoginAttemptGuard guard, CaptchaVerifier captcha,
            RateLimiter rateLimiter, SystemSettingsService settings, TokenService tokens, AccountLinkStore links) {
        this.links = links;
        this.users = users;
        this.passwords = passwords;
        this.legal = legal;
        this.verification = verification;
        this.guard = guard;
        this.captcha = captcha;
        this.rateLimiter = rateLimiter;
        this.settings = settings;
        this.tokens = tokens;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest req, Optional<CurrentPrincipal> caller, ClientContext client) {
        if (req.role() != Role.CUSTOMER && req.role() != Role.SELLER) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "ROLE_NOT_SELF_REGISTERABLE",
                    "Không thể tự đăng ký tài khoản loại này.");
        }
        int ipLimit = settings.getInt("auth.register_per_ip_per_hour", 5);
        if (!rateLimiter.tryAcquire("register_count:ip:" + client.ip(), ipLimit, Duration.ofHours(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS",
                    "Bạn thao tác quá nhanh, vui lòng thử lại sau.");
        }
        if (caller.isPresent()) {
            return createLinkedAccount(caller.get(), req, client);
        }
        if (!captcha.isValid(req.captchaToken(), client.ip())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "CAPTCHA_INVALID", "Vui lòng xác nhận bạn không phải robot.");
        }
        if (users.findByEmailAndType(req.email().trim(), req.role()).isPresent()) {
            throw emailTaken();
        }
        return createIdentity(req, client);
    }

    /**
     * What the seller sign-up asks next for this email: a new account's details, or signing in to the seller account it already has.
     * It tells whether an email has a seller account, as registering does, so it has a limit of its own per IP.
     */
    public EmailStatus emailStatus(String email, ClientContext client) {
        int limit = settings.getInt("auth.email_status_per_ip_per_hour", 30);
        if (!rateLimiter.tryAcquire("email_status:ip:" + client.ip(), limit, Duration.ofHours(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS",
                    "Bạn thao tác quá nhanh, vui lòng thử lại sau.");
        }
        return users.findByEmailAndType(email.trim(), Role.SELLER).isPresent() ? EmailStatus.SELLER : EmailStatus.NEW;
    }

    private RegisterResponse createIdentity(RegisterRequest req, ClientContext client) {
        requireNewAccountFields(req, req.name());
        User user = new User(req.email().trim(), passwords.encode(req.password()), req.name().trim(), req.role());
        try {
            user = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw emailTaken();
        }
        legal.recordAcceptance(PRINCIPAL_TYPE, user.getId(), List.of(termsFor(req.role()), DocumentType.PRIVACY_POLICY),
                req.acceptedDocumentIds(), req.marketingConsent(), client);
        verification.issue(user);
        return new RegisterResponse(RegisterResponse.Status.VERIFICATION_SENT, null);
    }

    /**
     * The signed-in account proves the email, so the new account of the other role is verified at once and linked to it. It still
     * gets a password of its own; the tokens returned are the new account's, for switching to it.
     */
    private RegisterResponse createLinkedAccount(CurrentPrincipal caller, RegisterRequest req, ClientContext client) {
        if (caller.isTeam()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Phiên của tài khoản chính hoặc thành viên không tạo được tài khoản.");
        }
        User me = users.findById(caller.id()).orElseThrow(RegistrationService::emailTaken);
        if (me.getAccountType() == req.role()) {
            throw new BusinessException(HttpStatus.CONFLICT, "ROLE_ALREADY_HELD", "Bạn đã có vai trò này.");
        }
        if (me.getAccountType() != Role.CUSTOMER && me.getAccountType() != Role.SELLER) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không tạo được tài khoản khách hàng hay bán hàng.");
        }
        if (users.findByEmailAndType(me.getEmail(), req.role()).isPresent()) {
            throw new BusinessException(HttpStatus.CONFLICT, "ACCOUNT_EXISTS_LINK_INSTEAD",
                    "Email này đã có tài khoản " + AccountLinkService.label(req.role()) + ". Hãy liên kết bằng mật khẩu của tài khoản đó.");
        }
        String name = req.name() == null || req.name().isBlank() ? me.getName() : req.name().trim();
        requireNewAccountFields(req, name);
        User user = new User(me.getEmail(), passwords.encode(req.password()), name, req.role());
        user.markEmailVerified();
        user.setPhone(me.getPhone());
        try {
            user = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw emailTaken();
        }
        legal.recordAcceptance(PRINCIPAL_TYPE, user.getId(), List.of(termsFor(req.role()), DocumentType.PRIVACY_POLICY),
                req.acceptedDocumentIds(), req.marketingConsent(), client);
        links.insert(me, user);
        return new RegisterResponse(RegisterResponse.Status.ACCOUNT_LINKED,
                TokenResponse.of(tokens.issue(user, req.role(), Instant.now())));
    }

    private void requireNewAccountFields(RegisterRequest req, String name) {
        if (req.password() == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PASSWORD_REQUIRED", "Vui lòng nhập mật khẩu.");
        }
        if (name == null || name.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "NAME_REQUIRED", "Vui lòng nhập họ tên.");
        }
        PasswordPolicy.require(req.password(), req.email(), name, "password");
    }

    /** NEW: no seller account for this email yet. SELLER: it has one, sign in instead. */
    public enum EmailStatus { NEW, SELLER }

    private static DocumentType termsFor(Role role) {
        return role == Role.SELLER ? DocumentType.SELLER_TERMS : DocumentType.CUSTOMER_TERMS;
    }

    private static BusinessException emailTaken() {
        return new BusinessException(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED",
                "Email này đã được đăng ký cho vai trò này.");
    }
}
