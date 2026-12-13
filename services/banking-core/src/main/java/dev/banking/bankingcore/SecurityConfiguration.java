package dev.banking.bankingcore;

import dev.banking.security.FirebaseIdentityProvider;
import dev.banking.security.IdentityProvider;
import dev.banking.security.SessionAuthenticationFilter;
import dev.banking.security.SessionCookies;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

@Configuration
@Import({FirebaseIdentityProvider.class, SessionCookies.class})
class SecurityConfiguration {
    @Bean
    UserDetailsService noLocalUsers() { return new InMemoryUserDetailsManager(); }

    @Bean
    SecurityFilterChain security(HttpSecurity http, IdentityProvider provider, SessionCookies cookies) throws Exception {
        var csrf = new CookieCsrfTokenRepository();
        csrf.setCookieCustomizer(cookie -> cookie.secure(cookies.secure()).httpOnly(true).sameSite("Strict").path("/"));
        return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(config -> config.csrfTokenRepository(csrf)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) -> {
                    int status = request.getRequestURI().startsWith("/api/v1/banking/") ? 401 : 403;
                    response.setStatus(status);
                    response.setContentType("application/problem+json");
                    response.setHeader("Cache-Control", "no-store");
                    response.getWriter().write("{\"title\":\"Authentication required\",\"status\":" + status + "}");
                }))
                .addFilterBefore(new SessionAuthenticationFilter(provider, cookies), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/api/v1/platform/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/banking/accounts/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/banking/accounts/me").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/banking/beneficiaries", "/api/v1/banking/transfers/me", "/api/v1/banking/transfers/review-queue").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/banking/beneficiaries", "/api/v1/banking/transfers", "/api/v1/banking/transfers/*/decision").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/banking/loans/me", "/api/v1/banking/loans/review-queue").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/banking/loans/me", "/api/v1/banking/loans/*/decision", "/api/v1/banking/loans/*/installments/*/repayments").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/banking/payments/me", "/api/v1/banking/payments/review-queue", "/api/v1/banking/payments/risk-signals").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/banking/payments/simulated", "/api/v1/banking/payments/*/decision").authenticated()
                        .anyRequest().denyAll()).build();
    }
}
