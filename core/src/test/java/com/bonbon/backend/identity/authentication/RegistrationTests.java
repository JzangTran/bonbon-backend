package com.bonbon.backend.identity.authentication;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.identity.authentication.services.TokenService;
import com.bonbon.backend.shared.mail.EmailSender;
import com.bonbon.backend.shared.mail.EmailSender.EmailMessage;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class RegistrationTests {

    private static final AtomicInteger IP = new AtomicInteger(1);
    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");

    @Autowired
    MockMvc mvc;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder passwords;

    @Autowired
    TokenService tokens;

    @MockitoBean
    EmailSender emailSender;

    String customerTermsId;
    String sellerTermsId;
    String privacyId;

    @BeforeEach
    void loadCurrentDocuments() throws Exception {
        customerTermsId = docId("CUSTOMER_TERMS");
        sellerTermsId = docId("SELLER_TERMS");
        privacyId = docId("PRIVACY_POLICY");
        clearInvocations(emailSender);
    }

    @Test
    void newCustomerIsCreatedUnverifiedWithConsentAndCanVerifyByLink() throws Exception {
        String email = unique("an");
        mvc.perform(register(email, "Bep-Sen-2027", "An", "CUSTOMER", customerTermsId, privacyId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("VERIFICATION_SENT"));

        User user = users.findAllByEmail(email).stream().findFirst().orElseThrow();
        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.getRoles()).containsExactly(Role.CUSTOMER);
        Integer consents = jdbc.sql("SELECT count(*) FROM consent_records WHERE principal_id = :id AND purpose = 'TERMS' AND granted")
                .param("id", user.getId()).query(Integer.class).single();
        assertThat(consents).isEqualTo(2);

        String rawToken = tokenFromEmailTo(email);
        mvc.perform(get("/api/auth/verify-email").param("token", rawToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("VERIFIED"));
        mvc.perform(get("/api/auth/verify-email").param("token", rawToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ALREADY_VERIFIED"));
        assertThat(users.findAllByEmail(email).stream().findFirst().orElseThrow().isEmailVerified()).isTrue();
    }

    @Test
    void registrationWithoutConsentIsRejected() throws Exception {
        mvc.perform(register(unique("noconsent"), "Bep-Sen-2027", "Binh", "CUSTOMER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
    }

    @Test
    void outdatedDocumentVersionIsRejectedWithConflict() throws Exception {
        mvc.perform(register(unique("stale"), "Bep-Sen-2027", "Chi", "CUSTOMER", UUID.randomUUID().toString(), privacyId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LEGAL_DOCUMENTS_CHANGED"));
    }

    @Test
    void shortPasswordFailsValidation() throws Exception {
        mvc.perform(register(unique("short"), "1234567", "Dung", "CUSTOMER", customerTermsId, privacyId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    /** The password policy runs after the record's checks, with the field named so the form can show the reason under it. */
    @Test
    void aCommonPasswordIsRefusedUnderTheField() throws Exception {
        mvc.perform(register(unique("weak"), "matkhau123", "Dung", "CUSTOMER", customerTermsId, privacyId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PASSWORD_TOO_WEAK"))
                .andExpect(jsonPath("$.errors[0].field").value("password"));
        String email = unique("chuaemail");
        mvc.perform(register(email, email.split("@")[0] + "!", "Dung", "CUSTOMER", customerTermsId, privacyId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PASSWORD_TOO_WEAK"));
    }

    @Test
    void aNameWithDigitsOrAnUndeliverableEmailFailsValidation() throws Exception {
        mvc.perform(register(unique("so"), "Bep-Sen-2027", "Dung 2", "CUSTOMER", customerTermsId, privacyId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("name"));
        mvc.perform(register("an@gmail", "Bep-Sen-2027", "Dung", "CUSTOMER", customerTermsId, privacyId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    @Test
    void theEmailStatusSaysWhetherTheEmailHasASellerAccount() throws Exception {
        String email = "status-" + System.nanoTime() + "@example.com";
        emailStatus(email).andExpect(jsonPath("$.status").value("NEW"));

        mvc.perform(register(email, "Bep-Sen-2027", "Khách", "CUSTOMER", docId("CUSTOMER_TERMS"), docId("PRIVACY_POLICY")))
                .andExpect(status().isCreated());
        // a customer account does not stop the same email from opening a seller account
        emailStatus(email).andExpect(jsonPath("$.status").value("NEW"));

        mvc.perform(register(email, "Quan-Moi-2027", "Chủ quán", "SELLER", sellerTermsId, privacyId)).andExpect(status().isCreated());
        emailStatus(email).andExpect(jsonPath("$.status").value("SELLER"));
    }

    private org.springframework.test.web.servlet.ResultActions emailStatus(String email) throws Exception {
        return mvc.perform(withIp(post("/api/auth/email-status")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\"}")).andExpect(status().isOk());
    }

    @Test
    void sameRoleTwiceIsRejected() throws Exception {
        String email = unique("dup");
        mvc.perform(register(email, "Bep-Sen-2027", "Em", "CUSTOMER", customerTermsId, privacyId)).andExpect(status().isCreated());
        mvc.perform(register(email.toUpperCase(), "Bep-Sen-2027", "Em", "CUSTOMER", customerTermsId, privacyId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"));
    }

    @Test
    void oneEmailRegistersASeparateSellerAccountWithItsOwnPassword() throws Exception {
        String email = verifiedUser("giang", Role.CUSTOMER);

        mvc.perform(register(email, "Bep-Lua-2028", "Giang", "SELLER", sellerTermsId, privacyId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("VERIFICATION_SENT"));
        User seller = users.findByEmailAndType(email, Role.SELLER).orElseThrow();
        User customer = users.findByEmailAndType(email, Role.CUSTOMER).orElseThrow();
        assertThat(seller.getId()).isNotEqualTo(customer.getId());
        assertThat(seller.getRoles()).containsExactly(Role.SELLER);
        assertThat(customer.getRoles()).containsExactly(Role.CUSTOMER);
        assertThat(seller.isEmailVerified()).isFalse();
        assertThat(passwords.matches("Bep-Lua-2028", seller.getPasswordHash())).isTrue();
        assertThat(passwords.matches("Bep-Sen-2027", customer.getPasswordHash())).isTrue();
        assertThat(tokenFromEmailTo(email)).isNotBlank();

        mvc.perform(register(email, "Bep-Lua-2029", "Giang", "SELLER", sellerTermsId, privacyId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"));
    }

    @Test
    void registeringTheOtherRoleWhileSignedInCreatesAVerifiedLinkedAccount() throws Exception {
        String email = verifiedUser("khanh", Role.CUSTOMER);
        User customer = users.findByEmailAndType(email, Role.CUSTOMER).orElseThrow();
        String access = tokens.issue(customer, Role.CUSTOMER, Instant.now()).accessToken();

        mvc.perform(withIp(post("/api/auth/register")).header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(email, "Bep-Lua-2028", null, "SELLER", sellerTermsId, privacyId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_LINKED"))
                .andExpect(jsonPath("$.tokens.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokens.role").value("SELLER"));
        User seller = users.findByEmailAndType(email, Role.SELLER).orElseThrow();
        assertThat(seller.isEmailVerified()).isTrue();
        assertThat(seller.getName()).isEqualTo(customer.getName());
        assertThat(passwords.matches("Bep-Lua-2028", seller.getPasswordHash())).isTrue();
        verify(emailSender, never()).send(any());

        mvc.perform(withIp(post("/api/auth/register")).header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(email, "Bep-Lua-2029", null, "CUSTOMER", customerTermsId, privacyId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROLE_ALREADY_HELD"));
    }

    @Test
    void anExistingAccountOfTheOtherRoleIsLinkedNotRegisteredAgain() throws Exception {
        String email = verifiedUser("hoa", Role.CUSTOMER);
        mvc.perform(register(email, "Bep-Lua-2028", "Hoa", "SELLER", sellerTermsId, privacyId)).andExpect(status().isCreated());
        String access = tokens.issue(users.findByEmailAndType(email, Role.CUSTOMER).orElseThrow(), Role.CUSTOMER, Instant.now()).accessToken();
        mvc.perform(withIp(post("/api/auth/register")).header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(email, "Bep-Lua-2029", null, "SELLER", sellerTermsId, privacyId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_EXISTS_LINK_INSTEAD"));
    }

    @Test
    void sixthRegistrationFromOneIpInAnHourIsRefused() throws Exception {
        String ip = "10.9.9." + IP.incrementAndGet();
        for (int i = 0; i < 5; i++) {
            mvc.perform(register(unique("burst" + i), "Bep-Sen-2027", "Burst", "CUSTOMER", customerTermsId, privacyId)
                    .with(r -> { r.setRemoteAddr(ip); return r; })).andExpect(status().isCreated());
        }
        mvc.perform(register(unique("burst6"), "Bep-Sen-2027", "Burst", "CUSTOMER", customerTermsId, privacyId)
                        .with(r -> { r.setRemoteAddr(ip); return r; }))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void resendAnswersTheSameForUnknownAndSendsForUnverified() throws Exception {
        mvc.perform(withIp(post("/api/auth/resend-verification")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + unique("ghost") + "\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("IF_NEEDED_SENT"));
        verify(emailSender, never()).send(any());

        String email = unique("lan");
        mvc.perform(register(email, "Bep-Sen-2027", "Lan", "CUSTOMER", customerTermsId, privacyId)).andExpect(status().isCreated());
        tokenFromEmailTo(email);
        clearInvocations(emailSender);

        mvc.perform(withIp(post("/api/auth/resend-verification")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        assertThat(tokenFromEmailTo(email)).isNotBlank();
    }

    @Test
    void invalidVerificationTokenIsRejected() throws Exception {
        mvc.perform(get("/api/auth/verify-email").param("token", "khong-hop-le"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_OR_EXPIRED_TOKEN"));
    }

    @Test
    void adminCannotBeSelfRegistered() throws Exception {
        mvc.perform(register(unique("admin"), "Bep-Sen-2027", "Admin", "ADMIN", customerTermsId, privacyId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_SELF_REGISTERABLE"));
    }

    // --- helpers

    private String docId(String type) throws Exception {
        String body = mvc.perform(get("/api/legal/documents/" + type)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String verifiedUser(String prefix, Role role) {
        User user = new User(unique(prefix), passwords.encode("Bep-Sen-2027"), prefix, role);
        user.markEmailVerified();
        return users.saveAndFlush(user).getEmail();
    }

    private String tokenFromEmailTo(String email) {
        ArgumentCaptor<EmailMessage> captor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender, timeout(5000).atLeastOnce()).send(captor.capture());
        EmailMessage message = captor.getAllValues().stream().filter(m -> m.to().equals(email)).reduce((a, b) -> b).orElseThrow();
        Matcher m = TOKEN.matcher(message.textBody());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private MockHttpServletRequestBuilder register(String email, String password, String name, String role, String... docIds) {
        return withIp(post("/api/auth/register")).contentType(MediaType.APPLICATION_JSON)
                .content(json(email, password, name, role, docIds));
    }

    private static String json(String email, String password, String name, String role, String... docIds) {
        StringBuilder sb = new StringBuilder("{\"email\":\"").append(email).append("\",\"role\":\"").append(role).append('"');
        if (password != null) sb.append(",\"password\":\"").append(password).append('"');
        if (name != null) sb.append(",\"name\":\"").append(name).append('"');
        if (docIds.length > 0) {
            sb.append(",\"acceptedDocumentIds\":[");
            for (int i = 0; i < docIds.length; i++) sb.append(i > 0 ? "," : "").append('"').append(docIds[i]).append('"');
            sb.append(']');
        }
        return sb.append('}').toString();
    }

    private static MockHttpServletRequestBuilder withIp(MockHttpServletRequestBuilder builder) {
        String ip = "10.0." + (IP.incrementAndGet() / 250) + "." + (IP.get() % 250 + 1);
        return builder.with(r -> { r.setRemoteAddr(ip); return r; });
    }

    private static String unique(String prefix) {
        return prefix + "-" + System.nanoTime() + "@example.com";
    }
}
