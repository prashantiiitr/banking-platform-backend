package dev.banking.bankingcore.accounts;

import dev.banking.security.SessionCookies;
import jakarta.servlet.http.HttpServletRequest;
import java.net.http.HttpClient;
import java.time.Duration;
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
        String session = cookies.read(request);
        if (session == null || session.isBlank()) throw new BankingFailure(401, "Sign in again to open an account.");
        try {
            var result = client.get().uri("/api/v1/customers/me/eligibility")
                    .header(HttpHeaders.COOKIE, cookies.name() + "=" + session)
                    .retrieve().body(Eligibility.class);
            if (result == null || !result.eligible()) throw new BankingFailure(403, "Approved simulated verification is required to open an account.");
        } catch (RestClientResponseException response) {
            if (response.getStatusCode().value() == 401) throw new BankingFailure(401, "Sign in again to open an account.");
            if (response.getStatusCode().value() == 403 || response.getStatusCode().value() == 404)
                throw new BankingFailure(403, "Approved simulated verification is required to open an account.");
            throw new BankingFailure(503, "Customer verification is temporarily unavailable.");
        } catch (RestClientException unavailable) {
            throw new BankingFailure(503, "Customer verification is temporarily unavailable.");
        }
    }

    private record Eligibility(boolean eligible) {}
}
