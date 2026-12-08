package com.bonbon.backend.identity.authentication.services;

import com.bonbon.backend.shared.mail.EmailSender;
import com.bonbon.backend.shared.mail.EmailSender.EmailMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.util.UriComponentsBuilder;

/** Sends authentication emails only after the transaction that created the token has committed. */
@Component
class AuthEmails {

    record VerificationEmailRequested(String email, String name, String rawToken, String account) {
    }

    /** {@code role}: the account the link is for (CUSTOMER, SELLER, ADMIN, DEVELOPER), so the page sends the person to the right sign-in. */
    record PasswordLinkRequested(String email, String name, String rawToken, boolean initialPassword, String account, String role) {
    }

    private final EmailSender sender;
    private final String webUrl;

    AuthEmails(EmailSender sender, @Value("${bonbon.app.web-url:http://localhost:5173}") String webUrl) {
        this.sender = sender;
        this.webUrl = webUrl;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onVerificationRequested(VerificationEmailRequested event) {
        String link = link("/verify-email", event.rawToken());
        sender.send(new EmailMessage(event.email(), "Xác thực email " + event.account() + " bonbon",
                "Chào " + event.name() + ",\n\n"
                        + "Bấm vào liên kết dưới đây để xác thực email của " + event.account() + " (hiệu lực 24 giờ):\n" + link + "\n\n"
                        + "Nếu bạn không đăng ký bonbon, hãy bỏ qua email này."));
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onPasswordLinkRequested(PasswordLinkRequested event) {
        String path = event.initialPassword() ? "/set-password" : "/reset-password";
        String link = UriComponentsBuilder.fromUriString(link(path, event.rawToken())).queryParam("for", event.role().toLowerCase(java.util.Locale.ROOT)).toUriString();
        String subject = (event.initialPassword() ? "Đặt mật khẩu " : "Đặt lại mật khẩu ") + event.account() + " bonbon";
        String validity = event.initialPassword() ? "24 giờ" : "1 giờ";
        sender.send(new EmailMessage(event.email(), subject,
                "Chào " + event.name() + ",\n\n"
                        + "Bấm vào liên kết dưới đây để đặt mật khẩu cho " + event.account() + " (hiệu lực " + validity + "). "
                        + "Mật khẩu này chỉ dùng cho " + event.account() + ", tài khoản khác cùng email giữ nguyên mật khẩu.\n" + link + "\n\n"
                        + "Nếu bạn không yêu cầu, hãy bỏ qua email này; mật khẩu hiện tại vẫn giữ nguyên."));
    }

    /** The account an email is about, since one address may hold several. */
    static String accountName(com.bonbon.backend.identity.authentication.entity.User user) {
        return "tài khoản " + AccountLinkService.label(user.getAccountType());
    }

    private String link(String path, String rawToken) {
        return UriComponentsBuilder.fromUriString(webUrl).path(path).queryParam("token", rawToken).toUriString();
    }
}
