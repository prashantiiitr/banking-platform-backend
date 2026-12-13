package dev.banking.customerservice.profile;

import dev.banking.security.*;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = {dev.banking.customerservice.CustomerServiceApplication.class, ProfileHttpTests.FakeIdentity.class},
    properties = {"banking.customers.enabled=true", "spring.datasource.url=jdbc:h2:mem:profiles;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver"})
@ActiveProfiles("local")
class ProfileHttpTests {
    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    final JsonMapper json = JsonMapper.builder().build();
    @BeforeEach void clear() {
        jdbc.sql("DELETE FROM customers.profile_audit").update();
        jdbc.sql("DELETE FROM customers.customer_roles").update();
        jdbc.sql("DELETE FROM customers.customer_profiles").update();
    }
    URI uri(String path) { return URI.create("http://localhost:" + port + "/api/v1/customers/" + path); }
    HttpClient client(String user) {
        var manager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        if (user != null) {
            var cookie = new HttpCookie("banking_session", user);
            cookie.setPath("/"); cookie.setVersion(0); manager.getCookieStore().add(uri("me"), cookie);
        }
        return HttpClient.newBuilder().cookieHandler(manager).build();
    }
    HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    String csrf(HttpClient client) throws Exception { return json.readTree(get(client, "csrf").body()).get("token").asText(); }
    HttpResponse<String> write(HttpClient client, String method, String body, String csrf) throws Exception {
        var request = HttpRequest.newBuilder(uri("me")).header("Content-Type", "application/json");
        if (csrf != null) request.header("X-XSRF-TOKEN", csrf);
        return client.send(request.method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> create(HttpClient client, String name) throws Exception {
        return write(client, "POST", json.writeValueAsString(Map.of("displayName", name)), csrf(client));
    }
    long count(String table) { return jdbc.sql("SELECT COUNT(*) FROM customers." + table).query(Long.class).single(); }

    @Test void directRequestsRequireAnIndependentlyVerifiedSession() throws Exception {
        var request = HttpRequest.newBuilder(uri("me")).header("X-User-Id", "alice").header("X-User-Role", "ADMIN").GET().build();
        assertThat(client(null).send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        assertThat(get(client("revoked"), "me").statusCode()).isEqualTo(401);
    }
    @Test void missingProfileReturns404WithoutCreatingDataOnRead() throws Exception {
        assertThat(get(client("alice"), "me").statusCode()).isEqualTo(404);
        assertThat(count("customer_profiles")).isZero();
    }
    @Test void createsProfileRoleAndAuditAtomically() throws Exception {
        var alice = client("alice"); var response = create(alice, "  Alice Singh  ");
        assertThat(response.statusCode()).isEqualTo(201);
        var body = json.readTree(response.body());
        assertThat(body.get("displayName").asText()).isEqualTo("Alice Singh");
        assertThat(body.get("email").asText()).isEqualTo("alice@example.test");
        assertThat(body.get("roles").toString()).isEqualTo("[\"CUSTOMER\"]");
        assertThat(body.get("version").asLong()).isZero();
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(count("customer_profiles")).isEqualTo(1);
        assertThat(count("customer_roles")).isEqualTo(1);
        assertThat(count("profile_audit")).isEqualTo(1);
        assertThat(get(alice, "me").body()).contains("Alice Singh");
    }
    @Test void ignoresNeitherForgedIdentityNorRoleFields() throws Exception {
        var alice = client("alice"); String token = csrf(alice);
        assertThat(write(alice, "POST", "{\"displayName\":\"Alice\",\"roles\":[\"ADMIN\"],\"firebaseUid\":\"bob\"}", token).statusCode()).isEqualTo(400);
        assertThat(count("customer_profiles")).isZero();
    }
    @Test void cannotReadAnotherCustomersProfile() throws Exception {
        var alice = client("alice"); create(alice, "Alice");
        var bob = client("bob"); assertThat(get(bob, "me").statusCode()).isEqualTo(404);
        var response = create(bob, "Bob"); String id = json.readTree(response.body()).get("id").asText();
        assertThat(get(alice, id).statusCode()).isEqualTo(403);
        assertThat(get(alice, "me").body()).contains("Alice").doesNotContain("bob@example.test");
    }
    @Test void csrfIsRequiredForWrites() throws Exception {
        var alice = client("alice");
        assertThat(write(alice, "POST", "{\"displayName\":\"Alice\"}", null).statusCode()).isEqualTo(403);
        assertThat(count("customer_profiles")).isZero();
    }
    @Test void invalidNamesDoNotPersist() throws Exception {
        var alice = client("alice");
        for (String name : List.of(" ", " A ", "A\nB", "x".repeat(101))) assertThat(create(alice, name).statusCode()).isEqualTo(400);
        assertThat(count("customer_profiles")).isZero();
    }
    @Test void duplicateCreationDoesNotResetOrGrantRoles() throws Exception {
        var alice = client("alice"); create(alice, "Original");
        assertThat(create(alice, "Replacement").statusCode()).isEqualTo(409);
        assertThat(get(alice, "me").body()).contains("Original").doesNotContain("Replacement");
        assertThat(count("profile_audit")).isEqualTo(1);
    }
    @Test void staleUpdateCannotOverwriteNewerData() throws Exception {
        var alice = client("alice"); create(alice, "Alice"); String token = csrf(alice);
        assertThat(write(alice, "PUT", "{\"displayName\":\"Updated Alice\",\"version\":0}", token).statusCode()).isEqualTo(200);
        assertThat(write(alice, "PUT", "{\"displayName\":\"Stale Alice\",\"version\":0}", csrf(alice)).statusCode()).isEqualTo(409);
        var saved = json.readTree(get(alice, "me").body());
        assertThat(saved.get("displayName").asText()).isEqualTo("Updated Alice");
        assertThat(saved.get("version").asLong()).isEqualTo(1);
        assertThat(count("profile_audit")).isEqualTo(2);
    }
    @Test void customerCannotCallAdminSummaryAndDatabaseRevocationTakesEffectImmediately() throws Exception {
        var alice = client("alice"); create(alice, "Alice");
        assertThat(get(alice, "admin/summary").statusCode()).isEqualTo(403);
        jdbc.sql("INSERT INTO customers.customer_roles (customer_id, role) SELECT id, 'ADMIN' FROM customers.customer_profiles WHERE firebase_uid='alice'").update();
        assertThat(get(alice, "admin/summary").statusCode()).isEqualTo(200);
        jdbc.sql("DELETE FROM customers.customer_roles WHERE role='ADMIN'").update();
        assertThat(get(alice, "admin/summary").statusCode()).isEqualTo(403);
    }
    @Test void suspendedProfilesCannotBeReadOrChanged() throws Exception {
        var alice = client("alice"); create(alice, "Alice"); String token = csrf(alice);
        jdbc.sql("UPDATE customers.customer_profiles SET status='SUSPENDED' WHERE firebase_uid='alice'").update();
        assertThat(get(alice, "me").statusCode()).isEqualTo(403);
        assertThat(write(alice, "PUT", "{\"displayName\":\"New name\",\"version\":0}", token).statusCode()).isEqualTo(403);
    }
    @Test void concurrentUpdatesHaveExactlyOneWinner() throws Exception {
        var alice = client("alice"); create(alice, "Alice"); String token = csrf(alice);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> write(alice, "PUT", "{\"displayName\":\"First writer\",\"version\":0}", token).statusCode());
            var second = pool.submit(() -> write(alice, "PUT", "{\"displayName\":\"Second writer\",\"version\":0}", token).statusCode());
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(count("profile_audit")).isEqualTo(2);
    }
    @Test void concurrentRegistrationCreatesOneProfile() throws Exception {
        var alice = client("alice"); String token = csrf(alice);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> write(alice, "POST", "{\"displayName\":\"Alice One\"}", token).statusCode());
            var second = pool.submit(() -> write(alice, "POST", "{\"displayName\":\"Alice Two\"}", token).statusCode());
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
        }
        assertThat(count("customer_profiles")).isEqualTo(1);
        assertThat(count("customer_roles")).isEqualTo(1);
        assertThat(count("profile_audit")).isEqualTo(1);
    }
    @Test void auditFailureRollsBackProfileAndRoleCreation() throws Exception {
        jdbc.sql("ALTER TABLE customers.profile_audit ADD CONSTRAINT reject_test_create CHECK (action <> 'PROFILE_CREATED')").update();
        try {
            var response = create(client("alice"), "Alice");
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body()).doesNotContain("INSERT", "SQL", "stackTrace");
            assertThat(count("customer_profiles")).isZero();
            assertThat(count("customer_roles")).isZero();
        } finally { jdbc.sql("ALTER TABLE customers.profile_audit DROP CONSTRAINT reject_test_create").update(); }
    }
    @TestConfiguration
    static class FakeIdentity {
        @Bean @Primary IdentityProvider identityProvider() {
            return new IdentityProvider() {
                public String createSession(String token) { throw new UnsupportedOperationException(); }
                public Identity verifySession(String cookie) {
                    if (!Set.of("alice", "bob").contains(cookie)) throw new AuthFailure(401, "Invalid session");
                    return new Identity(cookie, cookie + "@example.test", true);
                }
            };
        }
    }
}
