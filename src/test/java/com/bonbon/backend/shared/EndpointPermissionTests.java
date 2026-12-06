package com.bonbon.backend.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.bonbon.backend.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The security filter chain only demands *a* token for most paths; which role may call an endpoint is decided by
 * {@code @PreAuthorize} on the controller. A missing annotation under /api/admin or /api/merchant would let any
 * signed-in customer in, so every such endpoint must carry one (on the method or its class).
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class EndpointPermissionTests {

    /**
     * Endpoints that are deliberately open: public to guests, or for any signed-in person whatever the role (their own account,
     * notifications, support tickets). Everything else, the role-specific work, must name the permission it needs.
     */
    private static final List<String> OPEN = List.of("/api/auth/", "/api/public/", "/api/geo/", "/api/payments/", "/api/developer/", "/api/legal/documents/",
            "/api/app/config", "/api/feed", "/api/vendors", "/api/help-articles", "/api/support/tickets", "/api/support/attachments",
            "/api/notifications", "/api/push-devices", "/api/me/", "/api/account/");

    /** Open only as written: their siblings (`/api/categories/all`, the writes) are guarded. */
    private static final List<String> OPEN_EXACT = List.of("/api/categories", "/api/display-categories");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Test
    void everyRoleSpecificEndpointDeclaresWhoMayCallIt() {
        List<String> unguarded = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<RequestMappingInfo, HandlerMethod> e : mappings.getHandlerMethods().entrySet()) {
            HandlerMethod handler = e.getValue();
            boolean guarded = AnnotatedElementUtils.hasAnnotation(handler.getMethod(), PreAuthorize.class)
                    || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), PreAuthorize.class);
            for (String path : e.getKey().getPatternValues()) {
                boolean protectedPath = path.startsWith("/api/");
                if (!protectedPath || OPEN.stream().anyMatch(path::startsWith) || OPEN_EXACT.contains(path) && e.getKey().getMethodsCondition().getMethods().contains(org.springframework.web.bind.annotation.RequestMethod.GET)) {
                    continue;
                }
                checked++;
                if (!guarded) {
                    unguarded.add(e.getKey().getMethodsCondition() + " " + path + " (" + handler.getShortLogMessage() + ")");
                }
            }
        }
        assertThat(checked).as("endpoints checked").isGreaterThan(50);
        assertThat(unguarded).as("endpoints without @PreAuthorize").isEmpty();
    }
}
