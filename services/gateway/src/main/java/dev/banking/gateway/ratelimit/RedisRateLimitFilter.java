package dev.banking.gateway.ratelimit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import dev.banking.security.IdentityProvider.Identity;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class RedisRateLimitFilter extends OncePerRequestFilter {
    private static final RedisScript<Long> INCREMENT = new DefaultRedisScript<>(
            "local count=redis.call('INCR',KEYS[1]); if count==1 then redis.call('EXPIRE',KEYS[1],ARGV[1]); end; return count", Long.class);
    private final StringRedisTemplate redis;

    public RedisRateLimitFilter(StringRedisTemplate redis) { this.redis = redis; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.startsWith("/api/v1/platform/")
                || path.equals("/api/v1/auth/logout");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String bucket = bucket(request.getMethod(), path);
        int limit = limit(bucket);
        String key = "banking:rate:v1:" + bucket + ":" + digest(subject(request));
        try {
            Long count = redis.execute(INCREMENT, List.of(key), "60");
            if (count == null) throw new IllegalStateException("Redis returned no rate-limit count");
            if (count > limit) {
                response.setStatus(429);
                response.setHeader("Retry-After", "60");
                response.setHeader("Cache-Control", "no-store");
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                response.getWriter().write("{\"title\":\"Request limit reached\",\"status\":429}");
                return;
            }
        } catch (RuntimeException redisUnavailable) {
            if (isWrite(request.getMethod())) {
                response.setStatus(503);
                response.setHeader("Cache-Control", "no-store");
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                response.getWriter().write("{\"title\":\"Request protection is temporarily unavailable\",\"status\":503}");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private String bucket(String method, String path) {
        if ("POST".equals(method) && path.equals("/api/v1/auth/session")) return "login";
        if ("POST".equals(method) && path.startsWith("/api/v1/banking/transfers")) return "transfer-write";
        if (isWrite(method) && path.startsWith("/api/v1/banking/")) return "banking-write";
        if (isWrite(method)) return "api-write";
        return "api-read";
    }

    private int limit(String bucket) {
        return switch (bucket) {
            case "login" -> 10;
            case "transfer-write" -> 12;
            case "banking-write" -> 30;
            case "api-write" -> 30;
            default -> 180;
        };
    }

    private String subject(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated() && authentication.getPrincipal() instanceof Identity identity)
            return "uid:" + identity.uid();
        return "ip:" + request.getRemoteAddr();
    }

    private boolean isWrite(String method) {
        return "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method) || "DELETE".equals(method);
    }

    private String digest(String address) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(address).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
