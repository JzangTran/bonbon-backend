package com.bonbon.backend.identity.authentication;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.identity.authentication.services.AdminAccountService;
import com.bonbon.backend.identity.authentication.models.Role;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.identity.authentication.services.TokenService;
import com.bonbon.backend.shared.mail.EmailSender;
import com.bonbon.backend.shared.mail.EmailSender.EmailMessage;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AdminAuthTests {

    private static final AtomicInteger IP = new AtomicInteger(1);
    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");
    private static final String PASSWORD = "Bep-Sen-2027";

    @Autowired
    MockMvc mvc;

    @Autowired
    UserRepository users;

    @Autowired
    PasswordEncoder passwords;

    @Autowired
    TokenService tokens;

    @Autowired
    JwtDecoder decoder;

    @Autowired
    AdminAccountService admins;

    @MockitoBean
    EmailSender emailSender;

    String adminEmail;

    @BeforeEach
    void setUp() {
        clearInvocations(emailSender);
        adminEmail = user("admin", Role.ADMIN);
    }

    @Test
    void adminSignsInWithTheAdminPermissionBundle() throws Exception {
        String body = adminLogin(adminEmail, PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.activeRole").value("ADMIN"))
                .andReturn().getResponse().getContentAsString();
        String access = JsonPath.read(body, "$.tokens.accessToken");
        assertThat(decoder.decode(access).getClaimAsStringList(CurrentPrincipal.CLAIM_PERMISSIONS))
                .contains("admin:write", "merchant-approval:decide", "refund:process");
    }

    @Test
    void customerCannotUseTheAdminLogin() throws Exception {
        String customer = user("khach", Role.CUSTOMER);
        adminLogin(customer, PASSWORD).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void creatingAnAdminNeedsAdminWrite() throws Exception {
        String customerAccess = tokens.issue(users.findAllByEmail(user("nguoimua", Role.CUSTOMER)).stream().findFirst().orElseThrow(),
                Role.CUSTOMER, Instant.now()).accessToken();
        createAdmin(customerAccess, "moi-" + System.nanoTime() + "@example.com").andExpect(status().isForbidden());
        createAdmin(null, "moi-" + System.nanoTime() + "@example.com").andExpect(status().isUnauthorized());
    }

    @Test
    void newAdminSetsTheirOwnPasswordFromTheEmailedLinkThenSignsIn() throws Exception {
        String access = adminAccess();
        String newEmail = "admin2-" + System.nanoTime() + "@example.com";
        createAdmin(access, newEmail).andExpect(status().isCreated()).andExpect(jsonPath("$.id").isNotEmpty());

        User created = users.findAllByEmail(newEmail).stream().findFirst().orElseThrow();
        assertThat(created.hasPassword()).isFalse();
        assertThat(created.isEmailVerified()).isTrue();
        adminLogin(newEmail, PASSWORD).andExpect(status().isUnauthorized());

        ArgumentCaptor<EmailMessage> captor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender, timeout(5000)).send(captor.capture());
        assertThat(captor.getValue().textBody()).contains("/set-password?token=");
        Matcher m = TOKEN.matcher(captor.getValue().textBody());
        assertThat(m.find()).isTrue();

        // a set-password link is not a reset link and vice versa
        mvc.perform(json(post("/api/auth/reset-password"), "{\"token\":\"" + m.group(1) + "\",\"newPassword\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/auth/set-initial-password"), "{\"token\":\"" + m.group(1) + "\",\"newPassword\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isNoContent());
        adminLogin(newEmail, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void anAdministratorAccountIsSeparateFromTheSellerAccountOfItsEmail() throws Exception {
        String sellerEmail = user("nguoiban", Role.SELLER);
        createAdmin(adminAccess(), sellerEmail.toUpperCase()).andExpect(status().isCreated());
        createAdmin(adminAccess(), sellerEmail).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"));
        assertThat(users.findAllByEmail(sellerEmail)).extracting(User::getAccountType).containsExactly(Role.SELLER, Role.ADMIN);
    }

    @Test
    void adminLogoutRevokesTheSession() throws Exception {
        String body = adminLogin(adminEmail, PASSWORD).andReturn().getResponse().getContentAsString();
        String access = JsonPath.read(body, "$.tokens.accessToken");
        String refresh = JsonPath.read(body, "$.tokens.refreshToken");
        mvc.perform(json(post("/api/auth/logout"), "{\"refreshToken\":\"" + refresh + "\"}").header("Authorization", "Bearer " + access))
                .andExpect(status().isNoContent());
        createAdmin(access, "sau-dang-xuat-" + System.nanoTime() + "@example.com").andExpect(status().isUnauthorized());
    }

    @Test
    void firstAdminSeedIsIdempotent() {
        admins.seedFirstAdmin("seed-" + System.nanoTime() + "@example.com", PASSWORD);
        assertThat(users.existsWithRole(Role.ADMIN)).isTrue();
        assertThat(admins.seedFirstAdmin("seed2-" + System.nanoTime() + "@example.com", PASSWORD)).isFalse();
    }

    private String adminAccess() throws Exception {
        return JsonPath.read(adminLogin(adminEmail, PASSWORD).andReturn().getResponse().getContentAsString(), "$.tokens.accessToken");
    }

    private ResultActions adminLogin(String email, String password) throws Exception {
        return mvc.perform(json(post("/api/auth/login"), "{\"email\":\"" + email + "\",\"password\":\"" + password + "\",\"role\":\"ADMIN\"}"));
    }

    private ResultActions createAdmin(String access, String email) throws Exception {
        MockHttpServletRequestBuilder req = json(post("/api/accounts"), "{\"email\":\"" + email + "\",\"name\":\"Quản trị Hai\",\"role\":\"ADMIN\"}");
        if (access != null) {
            req = req.header("Authorization", "Bearer " + access);
        }
        return mvc.perform(req);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        String ip = "10.40." + (IP.get() / 250) + "." + (IP.incrementAndGet() % 250 + 1);
        return builder.contentType(MediaType.APPLICATION_JSON).content(body).with(r -> { r.setRemoteAddr(ip); return r; });
    }

    private String user(String prefix, Role role) {
        User u = new User(prefix + "-" + System.nanoTime() + "@example.com", passwords.encode(PASSWORD), prefix);
        u.addRole(role);
        u.markEmailVerified();
        return users.saveAndFlush(u).getEmail();
    }
}
