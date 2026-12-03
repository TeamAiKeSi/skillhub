package com.iflytek.skillhub.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

class VolcengineSupabaseProviderTest {

    private final VolcengineSupabaseProvider provider = new VolcengineSupabaseProvider("fixture-public");
    private HttpServer upstream;
    private OAuth2UserRequest request;

    @BeforeEach
    void startUserInfoEndpoint() throws Exception {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.start();
        String url = "http://127.0.0.1:" + upstream.getAddress().getPort();
        var registration = ClientRegistration.withRegistrationId(provider.getProvider())
                .clientId("fixture").clientSecret("fixture-secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationUri(url + "/authorize").redirectUri(url + "/callback")
                .tokenUri(url + "/token").userInfoUri(url + "/userinfo").userNameAttributeName("sub")
                .build();
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "fixture-access",
                Instant.now(), Instant.now().plusSeconds(60));
        request = new OAuth2UserRequest(registration, token);
    }

    @AfterEach
    void stopUserInfoEndpoint() {
        upstream.stop(0);
    }

    @Test
    void extractsOnlyExpectedProfileFactsWithBothHeaders() {
        respond("""
                {"sub":"subject-1","name":"Test user","email":"test@example.invalid","email_verified":true,
                 "role":"ADMIN","unrelated":"not-for-the-session"}
                """);
        var user = provider.loadUser(request);
        var claims = provider.extract(request, user);
        assertThat(claims).isEqualTo(new OAuthClaims("volcengine-supabase", "subject-1",
                "test@example.invalid", true, "Test user", java.util.Map.of()));
        assertThat(user.getAttributes()).doesNotContainKeys("role", "unrelated");
        assertThat(user.getAuthorities()).isEmpty();
    }

    @Test
    void acceptsSubjectOnlyAndRequiresBooleanVerification() {
        respond("""
                {"sub":"subject-2","email":"test@example.invalid","email_verified":"true"}
                """);
        var claims = provider.extract(request, provider.loadUser(request));
        assertThat(claims.subject()).isEqualTo("subject-2");
        assertThat(claims.providerLogin()).isNotBlank();
        assertThat(claims.emailVerified()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"sub\":\"  \"}", "{\"sub\":123}", "{\"email\":\"x@example.invalid\"}"})
    void rejectsMissingBlankAndNonStringSubject(String body) {
        respond(body);
        assertThatThrownBy(() -> provider.loadUser(request)).isInstanceOf(OAuth2AuthenticationException.class);
    }

    private void respond(String body) {
        upstream.createContext("/userinfo", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                if (!"fixture-public".equals(headers.getFirst("apikey"))
                        || !"Bearer fixture-access".equals(headers.getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                byte[] json = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, json.length);
                exchange.getResponseBody().write(json);
            }
        });
    }
}
