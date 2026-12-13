package dev.banking.gateway.auth;

import dev.banking.security.*;

import java.net.*;
import java.net.http.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = {dev.banking.gateway.GatewayApplication.class, SessionFlowTests.FakeIdentity.class})
@ActiveProfiles("local")
class SessionFlowTests {
    @LocalServerPort int port;
    final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    final JsonMapper json = JsonMapper.builder().build();
    URI uri(String path) { return URI.create("http://localhost:" + port + "/api/v1/auth/" + path); }
    HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    String csrf() throws Exception { return json.readTree(get("csrf").body()).get("token").asText(); }
    HttpResponse<String> post(String path, String body, String token) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json");
        if (token != null) request.header("X-XSRF-TOKEN", token);
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    @Test void loginRequiresCsrfEvenWithValidCredentials() throws Exception {
        assertThat(post("session", "{\"idToken\":\"valid\"}", null).statusCode()).isEqualTo(403);
    }
    @Test void anonymousCannotReadCurrentUser() throws Exception { assertThat(get("me").statusCode()).isEqualTo(401); }
    @Test void loginReturnsIdentityWithoutAcceptingBrowserRoles() throws Exception {
        var response = post("session", "{\"idToken\":\"valid\",\"role\":\"ADMIN\"}", csrf());
        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow()).contains("HttpOnly", "SameSite=Strict", "Max-Age=3600");
        var me = get("me");
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.body()).contains("customer-1").doesNotContain("ADMIN", "role", "valid-cookie");
        assertThat(me.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
    }
    @Test void rejectsInvalidToken() throws Exception {
        assertThat(post("session", "{\"idToken\":\"bad\"}", csrf()).statusCode()).isEqualTo(401);
    }
    @Test void rejectsBlankToken() throws Exception {
        assertThat(post("session", "{\"idToken\":\"\"}", csrf()).statusCode()).isEqualTo(400);
    }
    @Test void providerOutageDoesNotCreateCookie() throws Exception {
        var response = post("session", "{\"idToken\":\"outage\"}", csrf());
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().allValues("Set-Cookie")).noneMatch(cookie -> cookie.startsWith("banking_session="));
    }
    @Test void logoutClearsSessionAndRequiresCsrf() throws Exception {
        post("session", "{\"idToken\":\"valid\"}", csrf());
        assertThat(post("logout", "{}", null).statusCode()).isEqualTo(403);
        assertThat(get("me").statusCode()).isEqualTo(200);
        var response = post("logout", "{}", csrf());
        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0", "HttpOnly");
        assertThat(get("me").statusCode()).isEqualTo(401);
    }
    @Test void revokedCookieCannotAuthenticate() throws Exception {
        var request = HttpRequest.newBuilder(uri("me")).header("Cookie", "banking_session=revoked").GET().build();
        assertThat(client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
    }
    @TestConfiguration
    static class FakeIdentity {
        @Bean @Primary IdentityProvider provider() {
            return new IdentityProvider() {
                public String createSession(String token) {
                    if (token.equals("outage")) throw new AuthFailure(503, "Unavailable");
                    if (!token.equals("valid")) throw new AuthFailure(401, "Invalid token");
                    return "valid-cookie";
                }
                public Identity verifySession(String cookie) {
                    if (!cookie.equals("valid-cookie")) throw new AuthFailure(401, "Expired or revoked");
                    return new Identity("customer-1", "customer@example.test", true);
                }
            };
        }
    }
}
