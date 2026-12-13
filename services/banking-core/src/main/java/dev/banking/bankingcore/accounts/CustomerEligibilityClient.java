package dev.banking.bankingcore.accounts;

import dev.banking.security.SessionCookies;
import jakarta.servlet.http.HttpServletRequest;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class CustomerEligibilityClient {
    private final RestClient client;
    private final SessionCookies cookies;

    public CustomerEligibilityClient(@Value("${banking.customer-service-url}") String baseUrl, SessionCookies cookies) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.cookies = cookies;
    }

    public void requireEligible(HttpServletRequest request) {
        try {
            var result = client.get().uri("/api/v1/customers/me/eligibility")
                    .header(HttpHeaders.COOKIE, sessionCookie(request)).retrieve().body(Eligibility.class);
            if (result == null || !result.eligible()) throw new BankingFailure(403, "Approved simulated verification is required to open an account.");
        } catch (RestClientResponseException response) { throw map(response, "Approved simulated verification is required to open an account."); }
        catch (RestClientException unavailable) { throw new BankingFailure(503, "Customer verification is temporarily unavailable."); }
    }

    public void requireAnyRole(HttpServletRequest request, Set<String> acceptedRoles) {
        try {
            var profile = client.get().uri("/api/v1/customers/me")
                    .header(HttpHeaders.COOKIE, sessionCookie(request)).retrieve().body(CustomerProfile.class);
            if (profile == null) throw new BankingFailure(503, "Customer permissions are temporarily unavailable.");
            if (profile.roles() == null || profile.roles().stream().noneMatch(acceptedRoles::contains))
                throw new BankingFailure(403, "This action requires an authorized operations reviewer.");
        } catch (RestClientResponseException response) {
            throw map(response, "This action requires an authorized operations reviewer.");
        } catch (RestClientException unavailable) {
            throw new BankingFailure(503, "Customer permissions are temporarily unavailable.");
        }
    }

    private String sessionCookie(HttpServletRequest request) {
        String session = cookies.read(request);
        if (session == null || session.isBlank()) throw new BankingFailure(401, "Sign in again to continue.");
        return cookies.name() + "=" + session;
    }

    private BankingFailure map(RestClientResponseException response, String forbiddenMessage) {
        if (response.getStatusCode().value() == 401) return new BankingFailure(401, "Sign in again to continue.");
        if (response.getStatusCode().value() == 403 || response.getStatusCode().value() == 404)
            return new BankingFailure(403, forbiddenMessage);
        return new BankingFailure(503, "Customer service is temporarily unavailable.");
    }

    private record Eligibility(boolean eligible) {}
    private record CustomerProfile(UUID id, String displayName, String email, Set<String> roles,
            long version, Instant createdAt, Instant updatedAt) {}
}
