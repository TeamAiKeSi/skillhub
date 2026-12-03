package com.iflytek.skillhub.auth.oauth;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UnavailableVolcengineLoginFilterTest {

    private static final String START_PATH = "/oauth2/authorization/volcengine-supabase";

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unavailableRegistrationRedirectsWithOrWithoutAnExistingCookie(boolean hasCookie) throws Exception {
        var request = new MockHttpServletRequest("GET", "/hub" + START_PATH);
        request.setContextPath("/hub");
        request.setParameter("returnTo", "/space/team/skill?version=1.0.0");
        if (hasCookie) request.setCookies(new Cookie("SESSION", "expired"));
        var response = new MockHttpServletResponse();
        var filter = new UnavailableVolcengineLoginFilter(id -> null);

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getRedirectedUrl()).isEqualTo(
                "/hub/login?reason=volcengineUnavailable&returnTo=%2Fspace%2Fteam%2Fskill%3Fversion%3D1.0.0");
        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void placeholderClientDoesNotCarryAnExternalReturnTarget() throws Exception {
        var client = mock(ClientRegistration.class);
        when(client.getClientId()).thenReturn("local-placeholder");
        var filter = new UnavailableVolcengineLoginFilter(id -> client);
        var request = new MockHttpServletRequest("GET", START_PATH);
        request.setParameter("returnTo", "//example.invalid/outside");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getRedirectedUrl()).isEqualTo("/login?reason=volcengineUnavailable");
    }

    @Test
    void passesThroughConfiguredLoginAndAllOtherRequests() throws Exception {
        var client = mock(ClientRegistration.class);
        when(client.getClientId()).thenReturn("test-client");
        ClientRegistrationRepository enabled = id -> client;
        ClientRegistrationRepository disabled = id -> null;
        assertPassedThrough(enabled, "GET", START_PATH);
        assertPassedThrough(disabled, "GET", "/api/v1/auth/me");
        assertPassedThrough(disabled, "POST", START_PATH);
        assertPassedThrough(disabled, "GET", START_PATH + "-other");
    }

    private void assertPassedThrough(ClientRegistrationRepository registrations, String method, String path)
            throws Exception {
        var request = new MockHttpServletRequest(method, path);
        var chain = new MockFilterChain();
        new UnavailableVolcengineLoginFilter(registrations).doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isSameAs(request);
    }
}
