package dev.banking.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class SessionAuthenticationFilter extends OncePerRequestFilter {
    private final IdentityProvider provider;
    private final SessionCookies cookies;
    public SessionAuthenticationFilter(IdentityProvider provider, SessionCookies cookies) {
        this.provider = provider; this.cookies = cookies;
    }
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Verify the original cookie on each protected service, never forwarded identity headers.
        return !(request.getRequestURI().equals("/api/v1/auth/me")
                || request.getRequestURI().startsWith("/api/v1/customers/")
                || request.getRequestURI().startsWith("/api/v1/banking/"));
    }
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String cookie = cookies.read(request);
        if (cookie != null && !cookie.isBlank()) {
            try {
                var identity = provider.verifySession(cookie);
                // Identity carries no application roles. Each service resolves its own authorization state.
                var authentication = new UsernamePasswordAuthenticationToken(identity, null,
                        List.of());
                SecurityContextHolder.getContext().setAuthentication(authentication);
            } catch (AuthFailure failure) {
                response.setStatus(failure.status());
                response.setContentType("application/problem+json");
                response.setHeader("Cache-Control", "no-store");
                response.getWriter().write("{\"title\":\"Session unavailable\",\"status\":" + failure.status() + "}");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
