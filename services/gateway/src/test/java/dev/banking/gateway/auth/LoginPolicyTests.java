package dev.banking.gateway.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;

class LoginPolicyTests {
    @Test void requiresRecentVerifiedIdentity() {
        assertThatCode(() -> FirebaseIdentityProvider.validateLogin(true, 900L, 1000L)).doesNotThrowAnyException();
        assertThatThrownBy(() -> FirebaseIdentityProvider.validateLogin(false, 900L, 1000L)).isInstanceOf(AuthFailure.class);
        assertThatThrownBy(() -> FirebaseIdentityProvider.validateLogin(true, 100L, 1000L)).isInstanceOf(AuthFailure.class);
        assertThatThrownBy(() -> FirebaseIdentityProvider.validateLogin(true, null, 1000L)).isInstanceOf(AuthFailure.class);
        assertThatThrownBy(() -> FirebaseIdentityProvider.validateLogin(true, 1100L, 1000L)).isInstanceOf(AuthFailure.class);
    }
    @Test void secureCookiesByDefaultAndNoInsecureProductionOverride() {
        var cookies = new SessionCookies(true, new MockEnvironment());
        assertThat(cookies.issue("value").toString()).contains("__Host-banking_session", "Secure", "HttpOnly", "SameSite=Strict", "Path=/");
        assertThatThrownBy(() -> new SessionCookies(false, new MockEnvironment())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void distinguishesInvalidCredentialsFromProviderOutages() {
        assertThat(FirebaseIdentityProvider.failureFor(com.google.firebase.auth.AuthErrorCode.INVALID_ID_TOKEN).status()).isEqualTo(401);
        assertThat(FirebaseIdentityProvider.failureFor(com.google.firebase.auth.AuthErrorCode.CERTIFICATE_FETCH_FAILED).status()).isEqualTo(503);
        assertThat(FirebaseIdentityProvider.failureFor(null).status()).isEqualTo(503);
    }
    @Test void unconfiguredProviderFailsClosed() {
        assertThatThrownBy(() -> new FirebaseIdentityProvider(false, "").createSession("anything"))
                .isInstanceOf(AuthFailure.class).hasMessageContaining("not configured");
    }
}
