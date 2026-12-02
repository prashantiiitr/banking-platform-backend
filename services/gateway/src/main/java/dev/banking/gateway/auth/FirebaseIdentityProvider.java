package dev.banking.gateway.auth;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import com.google.firebase.auth.SessionCookieOptions;
import java.io.IOException;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FirebaseIdentityProvider implements IdentityProvider {
    public static final long SESSION_SECONDS = 3600;
    private final boolean enabled;
    private final String projectId;
    private volatile FirebaseAuth auth;

    public FirebaseIdentityProvider(@Value("${banking.auth.enabled:false}") boolean enabled,
            @Value("${banking.auth.project-id:}") String projectId) {
        this.enabled = enabled;
        this.projectId = projectId;
    }

    private synchronized FirebaseAuth auth() {
        if (!enabled || projectId.isBlank()) {
            throw new AuthFailure(503, "Sign-in is not configured yet.");
        }
        if (System.getenv("FIREBASE_AUTH_EMULATOR_HOST") != null) {
            throw new AuthFailure(503, "Emulator authentication is not enabled in this build.");
        }
        if (auth == null) {
            try {
                var options = FirebaseOptions.builder().setProjectId(projectId)
                        .setCredentials(GoogleCredentials.getApplicationDefault()).build();
                var app = FirebaseApp.initializeApp(options, "banking-session-auth");
                auth = FirebaseAuth.getInstance(app);
            } catch (IOException | IllegalArgumentException ex) {
                throw new AuthFailure(503, "Sign-in is temporarily unavailable.");
            }
        }
        return auth;
    }

    @Override
    public String createSession(String idToken) {
        var firebase = auth();
        try {
            var token = firebase.verifyIdToken(idToken, true);
            validateLogin(token.isEmailVerified(), token.getClaims().get("auth_time"), Instant.now().getEpochSecond());
            return firebase.createSessionCookie(idToken, SessionCookieOptions.builder()
                    .setExpiresIn(SESSION_SECONDS * 1000).build());
        } catch (FirebaseAuthException ex) {
            throw failureFor(ex.getAuthErrorCode());
        } catch (IllegalArgumentException ex) {
            throw new AuthFailure(401, "Sign-in could not be verified. Please sign in again.");
        }
    }

    static AuthFailure failureFor(AuthErrorCode code) {
        if (code == null) return new AuthFailure(503, "Identity verification is temporarily unavailable.");
        return switch (code) {
            case EXPIRED_ID_TOKEN, EXPIRED_SESSION_COOKIE, INVALID_ID_TOKEN, INVALID_SESSION_COOKIE,
                    REVOKED_ID_TOKEN, REVOKED_SESSION_COOKIE, USER_DISABLED, USER_NOT_FOUND ->
                new AuthFailure(401, "Your credentials could not be verified. Please sign in again.");
            default -> new AuthFailure(503, "Identity verification is temporarily unavailable.");
        };
    }

    static void validateLogin(boolean emailVerified, Object authTime, long now) {
        if (!emailVerified) throw new AuthFailure(403, "Verify your email before signing in.");
        if (!(authTime instanceof Number time) || time.longValue() > now + 30
                || now - time.longValue() > 300) {
            throw new AuthFailure(401, "Please sign in again to start a new session.");
        }
    }

    @Override
    public Identity verifySession(String cookie) {
        var firebase = auth();
        try {
            FirebaseToken token = firebase.verifySessionCookie(cookie, true);
            if (!token.isEmailVerified()) throw new AuthFailure(401, "Email verification is required.");
            return new Identity(token.getUid(), token.getEmail(), token.isEmailVerified());
        } catch (FirebaseAuthException ex) {
            throw failureFor(ex.getAuthErrorCode());
        } catch (IllegalArgumentException ex) {
            throw new AuthFailure(401, "Your session has expired. Please sign in again.");
        }
    }
}
