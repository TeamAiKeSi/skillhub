package com.iflytek.skillhub.auth.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
@Profile(VolcengineSupabaseProvider.ID)
final class VolcengineSupabaseProvider implements ProviderOAuth2UserService,
        OAuthClaimsExtractor, ProviderAuthorizationRequestCustomizer {

    static final String ID = "volcengine-supabase";
    private static final int MAX_USERINFO_BYTES = 64 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();
    private final RestClient userInfoClient;

    VolcengineSupabaseProvider(@Value("${OAUTH2_VOLCENGINE_SUPABASE_API_KEY}") String publicApiKey) {
        Assert.hasText(publicApiKey, "A project public API key is required");
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(10));
        userInfoClient = RestClient.builder().requestFactory(factory)
                .defaultHeader("apikey", publicApiKey).build();
    }

    @Override
    public String getProvider() {
        return ID;
    }

    @Override
    public void customize(OAuth2AuthorizationRequest.Builder builder) {
        OAuth2AuthorizationRequestCustomizers.withPkce().accept(builder);
    }

    @Override
    public OAuth2User loadUser(OAuth2UserRequest request) {
        String uri = request.getClientRegistration().getProviderDetails().getUserInfoEndpoint().getUri();
        JsonNode profile;
        try {
            profile = userInfoClient.get().uri(uri).accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> headers.setBearerAuth(request.getAccessToken().getTokenValue()))
                    .exchange((outbound, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw invalidUserInfo();
                        }
                        byte[] bytes = response.getBody().readNBytes(MAX_USERINFO_BYTES + 1);
                        if (bytes.length > MAX_USERINFO_BYTES) {
                            throw invalidUserInfo();
                        }
                        return JSON.readTree(bytes);
                    });
        } catch (RestClientException e) {
            throw invalidUserInfo();
        }

        String subject = profile == null ? null : profile.path("sub").textValue();
        if (subject == null || subject.isBlank() || subject.length() > 256) {
            throw invalidUserInfo();
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("sub", subject);
        String name = profile.path("name").textValue();
        attributes.put("name", name != null && !name.isBlank() && name.length() <= 128 ? name : "Supabase user");
        String email = profile.path("email").textValue();
        if (email != null && !email.isBlank() && email.length() <= 256) {
            attributes.put("email", email);
            attributes.put("email_verified", profile.path("email_verified").isBoolean()
                    && profile.get("email_verified").booleanValue());
        }
        return new DefaultOAuth2User(List.of(), attributes, "sub");
    }

    @Override
    public OAuthClaims extract(OAuth2UserRequest request, OAuth2User user) {
        return new OAuthClaims(ID, user.getName(), user.getAttribute("email"),
                Boolean.TRUE.equals(user.getAttribute("email_verified")), user.getAttribute("name"), Map.of());
    }

    private static OAuth2AuthenticationException invalidUserInfo() {
        return new OAuth2AuthenticationException(new OAuth2Error("invalid_user_info_response",
                "Could not load a valid Supabase user profile", null));
    }
}
