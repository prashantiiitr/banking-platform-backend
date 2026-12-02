package dev.banking.gateway.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
public class SessionCookies {
    private final boolean secure;
    public SessionCookies(@Value("${banking.auth.secure-cookies:true}") boolean secure, Environment environment) {
        if (!secure && !Arrays.asList(environment.getActiveProfiles()).contains("local")) {
            throw new IllegalArgumentException("Insecure cookies require the local profile.");
        }
        this.secure = secure;
    }
    public boolean secure() { return secure; }
    public String name() { return secure ? "__Host-banking_session" : "banking_session"; }
    public String read(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        for (Cookie cookie : request.getCookies()) {
            if (name().equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }
    public ResponseCookie issue(String value) {
        return cookie(value, Duration.ofSeconds(FirebaseIdentityProvider.SESSION_SECONDS));
    }
    public ResponseCookie clear() { return cookie("", Duration.ZERO); }
    private ResponseCookie cookie(String value, Duration duration) {
        return ResponseCookie.from(name(), value).httpOnly(true).secure(secure)
                .sameSite("Strict").path("/").maxAge(duration).build();
    }
}
