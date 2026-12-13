package dev.banking.gateway.auth;

import dev.banking.security.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final IdentityProvider provider;
    private final SessionCookies cookies;
    public AuthController(IdentityProvider provider, SessionCookies cookies) {
        this.provider = provider; this.cookies = cookies;
    }
    public record LoginRequest(String idToken) {}
    public record CurrentUser(String uid, String email, boolean emailVerified) {}

    @GetMapping("/csrf")
    public ResponseEntity<Map<String, String>> csrf(CsrfToken token) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Map.of("token", token.getToken(), "headerName", token.getHeaderName()));
    }

    @PostMapping("/session")
    public ResponseEntity<Void> login(@RequestBody LoginRequest input) {
        if (input.idToken() == null || input.idToken().isBlank() || input.idToken().length() > 16384) {
            throw new AuthFailure(400, "A valid sign-in token is required.");
        }
        String session = provider.createSession(input.idToken());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.issue(session).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    @GetMapping("/me")
    public ResponseEntity<CurrentUser> me(@AuthenticationPrincipal IdentityProvider.Identity identity) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new CurrentUser(identity.uid(), identity.email(), identity.emailVerified()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        // Clear this browser session even if the old Firebase cookie has expired.
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }
}
