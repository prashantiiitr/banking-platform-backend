package dev.banking.gateway.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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
        // Only the current-user route needs a session today; business services remain deny-all.
        return !request.getRequestURI().equals("/api/v1/auth/me");
    }
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String cookie = cookies.read(request);
        if (cookie != null && !cookie.isBlank()) {
            try {
                var identity = provider.verifySession(cookie);
                // Privileged roles are never accepted from browser input or self-registration.
                var authentication = new UsernamePasswordAuthenticationToken(identity, null,
                        List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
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
