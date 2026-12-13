package dev.banking.gateway;

import com.sun.net.httpserver.HttpServer;
import dev.banking.security.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = {GatewayApplication.class, CustomerRouteTests.IdentityStub.class})
@ActiveProfiles("local")
class CustomerRouteTests {
    static HttpServer upstream;
    static final AtomicReference<String> cookieSeen = new AtomicReference<>();
    static final AtomicReference<String> spoofedUserSeen = new AtomicReference<>();
    static final AtomicReference<String> csrfSeen = new AtomicReference<>();
    static final AtomicReference<String> methodSeen = new AtomicReference<>();
    @LocalServerPort int port;
    @DynamicPropertySource
    static void upstream(DynamicPropertyRegistry registry) throws Exception {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/api/v1/customers/me", exchange -> {
            cookieSeen.set(exchange.getRequestHeaders().getFirst("Cookie"));
            spoofedUserSeen.set(exchange.getRequestHeaders().getFirst("X-User-Id"));
            csrfSeen.set(exchange.getRequestHeaders().getFirst("X-XSRF-TOKEN"));
            methodSeen.set(exchange.getRequestMethod());
            byte[] body = "{\"forwarded\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body); exchange.close();
        });
        upstream.start();
        registry.add("spring.cloud.gateway.server.webmvc.routes[4].uri", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
    }
    @AfterAll static void stop() { upstream.stop(0); }
    URI uri(String path) { return URI.create("http://localhost:" + port + path); }
    @Test void forwardsOriginalSessionButStripsUntrustedIdentityHeaders() throws Exception {
        var client = HttpClient.newHttpClient();
        var request = HttpRequest.newBuilder(uri("/api/v1/customers/me"))
                .header("Cookie", "banking_session=valid-cookie").header("X-User-Id", "another-user").GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(cookieSeen.get()).contains("banking_session=valid-cookie");
        assertThat(spoofedUserSeen.get()).isNull();
    }
    @Test void forwardsCsrfHeaderAndCookieForIndependentDownstreamChecks() throws Exception {
        var manager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        var client = HttpClient.newBuilder().cookieHandler(manager).build();
        var csrf = client.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build(), HttpResponse.BodyHandlers.ofString());
        String token = JsonMapper.builder().build().readTree(csrf.body()).get("token").asText();
        var session = new HttpCookie("banking_session", "valid-cookie"); session.setVersion(0); session.setPath("/");
        manager.getCookieStore().add(uri("/"), session);
        var request = HttpRequest.newBuilder(uri("/api/v1/customers/me")).header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", token).POST(HttpRequest.BodyPublishers.ofString("{\"displayName\":\"Alice\"}")).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(methodSeen.get()).isEqualTo("POST");
        assertThat(csrfSeen.get()).isEqualTo(token);
        assertThat(cookieSeen.get()).contains("XSRF-TOKEN=" + token, "banking_session=valid-cookie");
    }
    @Test void rejectsAnonymousRequestsBeforeProxying() throws Exception {
        var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri("/api/v1/customers/me")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(401);
    }
    @TestConfiguration
    static class IdentityStub {
        @Bean @Primary IdentityProvider provider() {
            return new IdentityProvider() {
                public String createSession(String token) { throw new UnsupportedOperationException(); }
                public Identity verifySession(String cookie) {
                    if (!cookie.equals("valid-cookie")) throw new AuthFailure(401, "Invalid session");
                    return new Identity("alice", "alice@example.test", true);
                }
            };
        }
    }
}
