package com.bonbon.backend.identity.authentication;

import com.bonbon.backend.identity.authentication.models.Role;

import java.util.concurrent.atomic.AtomicInteger;

import com.bonbon.backend.TestcontainersConfiguration;
import com.bonbon.backend.identity.authentication.entity.User;
import com.bonbon.backend.identity.authentication.repository.UserRepository;
import com.bonbon.backend.shared.security.CaptchaVerifier;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class LoginTests {

    private static final AtomicInteger IP = new AtomicInteger(1);
    private static final String PASSWORD = "Bep-Sen-2027";

    @Autowired
    MockMvc mvc;

    @Autowired
    UserRepository users;

    @Autowired
    PasswordEncoder passwords;

    @Autowired
    JwtDecoder decoder;

    /** Real CAPTCHA is off in tests; this stand-in accepts only the token "solved". */
    @MockitoBean
    CaptchaVerifier captcha;

    String ip;

    @BeforeEach
    void setUp() {
        when(captcha.isValid(any(), any())).thenReturn(false);
        when(captcha.isValid(eq("solved"), any())).thenReturn(true);
        ip = "10.20." + (IP.get() / 250) + "." + (IP.incrementAndGet() % 250 + 1);
    }

    @Test
    void singleRoleCustomerGetsTokensDirectly() throws Exception {
        String email = user("an", true, Role.CUSTOMER);
        login(email, PASSWORD, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokens.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokens.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.user.activeRole").value("CUSTOMER"))
                .andExpect(jsonPath("$.user.availableRoles[0]").value("CUSTOMER"));
    }

    @Test
    void unknownEmailAndWrongPasswordLookTheSame() throws Exception {
        String email = user("binh", true, Role.CUSTOMER);
        String wrong = login(email, "sai-mat-khau", null).andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String unknown = login("khong-co-" + System.nanoTime() + "@example.com", PASSWORD, null)
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertThat(wrong).isEqualTo(unknown);
        assertThat((String) JsonPath.read(wrong, "$.code")).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void unverifiedEmailIsBlockedAfterACorrectPassword() throws Exception {
        String email = user("chi", false, Role.CUSTOMER);
        login(email, PASSWORD, null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
    }

    @Test
    void threeFailuresRequireCaptchaThenSolvingItLetsTheOwnerIn() throws Exception {
        String email = user("dung", true, Role.SELLER);
        for (int i = 0; i < 3; i++) {
            login(email, "sai-" + i, null).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CAPTCHA_REQUIRED"));
        login(email, PASSWORD, "solved").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.activeRole").value("SELLER"));
        // success clears the counters: no captcha on the next attempt
        login(email, PASSWORD, null).andExpect(status().isOk());
    }

    @Test
    void oneEmailSignsInToTheAccountOfTheRoleAskedWithThatAccountsPassword() throws Exception {
        String email = "em-" + System.nanoTime() + "@example.com";
        account(email, Role.CUSTOMER, PASSWORD);
        account(email, Role.SELLER, "Quan-Em-2027");

        login(email, "Quan-Em-2027", null, "SELLER").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.activeRole").value("SELLER"))
                .andExpect(jsonPath("$.user.availableRoles.length()").value(1));
        login(email, PASSWORD, null, "SELLER").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        // without a role the password decides which account opens
        login(email, PASSWORD, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.activeRole").value("CUSTOMER"));
        login(email, "Quan-Em-2027", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.activeRole").value("SELLER"));
        login(email, PASSWORD, null, "DEVELOPER").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ROLE"));
    }

    @Test
    void aPasswordOpeningBothAccountsNeedsTheRole() throws Exception {
        String email = "phuong-" + System.nanoTime() + "@example.com";
        account(email, Role.CUSTOMER, PASSWORD);
        account(email, Role.SELLER, PASSWORD);
        login(email, PASSWORD, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROLE_REQUIRED"))
                .andExpect(jsonPath("$.roles.length()").value(2));
        login(email, PASSWORD, null, "CUSTOMER").andExpect(status().isOk());
    }

    @Test
    void linkedAccountsSwitchWithoutSigningInAgainKeepingAuthTime() throws Exception {
        String email = "giang-" + System.nanoTime() + "@example.com";
        account(email, Role.CUSTOMER, PASSWORD);
        account(email, Role.SELLER, "Quan-Giang-2027");
        String customerAccess = JsonPath.read(login(email, PASSWORD, null, "CUSTOMER").andReturn().getResponse().getContentAsString(),
                "$.tokens.accessToken");

        mvc.perform(json(post("/api/auth/switch-role"), "{\"role\":\"SELLER\"}").header("Authorization", "Bearer " + customerAccess))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_LINKED"));
        mvc.perform(json(get("/api/auth/link"), "").header("Authorization", "Bearer " + customerAccess))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(false))
                .andExpect(jsonPath("$.otherRole").value("SELLER"))
                .andExpect(jsonPath("$.otherAccountExists").value(true));
        // the other account's own password proves it; the customer password does not
        mvc.perform(json(post("/api/auth/link"), "{\"password\":\"" + PASSWORD + "\"}").header("Authorization", "Bearer " + customerAccess))
                .andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/auth/link"), "{\"password\":\"Quan-Giang-2027\"}").header("Authorization", "Bearer " + customerAccess))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(true));

        String body = mvc.perform(json(post("/api/auth/switch-role"), "{\"role\":\"SELLER\"}")
                        .header("Authorization", "Bearer " + customerAccess))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.activeRole").value("SELLER"))
                .andExpect(jsonPath("$.user.availableRoles.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        String sellerAccess = JsonPath.read(body, "$.tokens.accessToken");
        assertThat(decoder.decode(sellerAccess).getSubject()).isNotEqualTo(decoder.decode(customerAccess).getSubject());

        Object before = decoder.decode(customerAccess).getClaims().get(CurrentPrincipal.CLAIM_AUTH_TIME);
        Object after = decoder.decode(sellerAccess).getClaims().get(CurrentPrincipal.CLAIM_AUTH_TIME);
        assertThat(after).isEqualTo(before);

        // either side may unlink; switching then needs a sign-in again
        mvc.perform(json(delete("/api/auth/link"), "").header("Authorization", "Bearer " + sellerAccess))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(false));
        mvc.perform(json(post("/api/auth/switch-role"), "{\"role\":\"CUSTOMER\"}").header("Authorization", "Bearer " + sellerAccess))
                .andExpect(status().isForbidden());
    }

    @Test
    void switchingWithoutAnAccountIsRefused() throws Exception {
        String email = user("hoa", true, Role.CUSTOMER);
        String access = JsonPath.read(login(email, PASSWORD, null).andReturn().getResponse().getContentAsString(), "$.tokens.accessToken");
        mvc.perform(json(post("/api/auth/switch-role"), "{\"role\":\"SELLER\"}").header("Authorization", "Bearer " + access))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_LINKED"));
        mvc.perform(json(post("/api/auth/link"), "{\"password\":\"x\"}").header("Authorization", "Bearer " + access))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OTHER_ACCOUNT_NOT_FOUND"));
        mvc.perform(json(post("/api/auth/switch-role"), "{\"role\":\"SELLER\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCannotSignInThroughTheAppLogin() throws Exception {
        String email = user("quantri", true, Role.ADMIN);
        login(email, PASSWORD, null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    private ResultActions login(String email, String password, String captchaToken) throws Exception {
        return login(email, password, captchaToken, null);
    }

    private ResultActions login(String email, String password, String captchaToken, String role) throws Exception {
        String captchaJson = captchaToken == null ? "" : ",\"captchaToken\":\"" + captchaToken + "\"";
        String roleJson = role == null ? "" : ",\"role\":\"" + role + "\"";
        return mvc.perform(json(post("/api/auth/login"),
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"" + captchaJson + roleJson + "}"));
    }

    private void account(String email, Role role, String password) {
        User user = new User(email, passwords.encode(password), "Giang", role);
        user.markEmailVerified();
        users.saveAndFlush(user);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        String clientIp = ip;
        return builder.contentType(MediaType.APPLICATION_JSON).content(body).with(r -> { r.setRemoteAddr(clientIp); return r; });
    }

    private String user(String prefix, boolean verified, Role... roles) {
        User user = new User(prefix + "-" + System.nanoTime() + "@example.com", passwords.encode(PASSWORD), prefix);
        for (Role role : roles) {
            user.addRole(role);
        }
        if (verified) {
            user.markEmailVerified();
        }
        return users.saveAndFlush(user).getEmail();
    }
}
