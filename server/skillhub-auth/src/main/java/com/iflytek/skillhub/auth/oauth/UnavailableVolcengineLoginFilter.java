package com.iflytek.skillhub.auth.oauth;

import com.iflytek.skillhub.auth.policy.RouteSecurityPolicyRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

public final class UnavailableVolcengineLoginFilter extends OncePerRequestFilter {

    private final ClientRegistrationRepository registrations;
    private final DefaultRedirectStrategy redirect = new DefaultRedirectStrategy();

    public UnavailableVolcengineLoginFilter(ClientRegistrationRepository registrations) {
        this.registrations = registrations;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"GET".equals(request.getMethod())
                || !("/oauth2/authorization/" + VolcengineSupabaseProvider.ID)
                        .equals(RouteSecurityPolicyRegistry.requestPath(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var registration = registrations.findByRegistrationId(VolcengineSupabaseProvider.ID);
        if (registration != null && OAuthLoginRedirectSupport.hasConfiguredClientId(registration.getClientId())) {
            chain.doFilter(request, response);
            return;
        }
        String target = "/login?reason=volcengineUnavailable";
        String returnTo = OAuthLoginRedirectSupport.sanitizeReturnTo(request.getParameter("returnTo"));
        if (returnTo != null) {
            target += "&returnTo=" + URLEncoder.encode(returnTo, StandardCharsets.UTF_8);
        }
        redirect.sendRedirect(request, response, target);
    }
}
