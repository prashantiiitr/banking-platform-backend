package dev.banking.gateway.auth;

public interface IdentityProvider {
    record Identity(String uid, String email, boolean emailVerified) {}
    String createSession(String idToken);
    Identity verifySession(String cookie);
}
