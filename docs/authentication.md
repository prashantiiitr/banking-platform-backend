# Authentication coding checkpoint

Firebase email/password and Google sign-in exchange a freshly verified ID token for a one-hour server-managed session cookie. Verified email and recent authentication (five minutes) are required. The gateway verifies session revocation for each current-user request. Credentials are never stored in browser localStorage by this implementation.

Endpoints: GET `/api/v1/auth/csrf`, POST `/api/v1/auth/session` with `{ "idToken": "..." }`, GET `/api/v1/auth/me`, POST `/api/v1/auth/logout`. Mutating endpoints require the CSRF token returned by the CSRF endpoint in its named header, plus the CSRF cookie. CSRF is enforced even for login/logout.

Default session cookies are Secure, HttpOnly, SameSite=Strict and use the `__Host-` prefix. For local HTTP only, activate the `local` Spring profile; the cookie name becomes `banking_session`. The application rejects insecure cookie configuration outside that profile. Hosting/TLS integration remains deferred.

To connect a real Firebase project later, enable Email/Password and Google providers and configure authorized domains. Set `FIREBASE_AUTH_ENABLED=true`, `FIREBASE_PROJECT_ID` and `GOOGLE_APPLICATION_CREDENTIALS` to a private service-account file outside Git. The server remains safely disabled without that configuration. Firebase Auth Emulator bypasses are deliberately rejected in this implementation; tests use an injected provider fake confined to test code.

The current-user response contains only the verified Firebase identity. Customer profiles and roles belong to the customer service and its database; self-service registration can grant only CUSTOMER. Staff roles have no public assignment endpoint. The customer service independently verifies the original session cookie and applies CSRF protection to writes. Other business-service APIs remain deny-all until their own ownership checks are implemented.

Logout clears this browser's cookie, including when it has expired. It does not invalidate a copied cookie on another device. All-device revocation and server-side session inventory are future work; current cookies expire after one hour and Firebase revocation is checked on `/me`.

Live Firebase verification, project credentials, gateway-to-service identity integration, distributed rate limiting, privileged MFA and cloud deployment are not claimed complete. Network/SDK failures fail closed. Never log ID tokens, cookies, passwords or service-account JSON.

References: https://firebase.google.com/docs/auth/admin/manage-cookies and https://firebase.google.com/docs/auth/web/password-auth
