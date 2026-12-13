package dev.banking.customerservice.profile;

import dev.banking.security.IdentityProvider.Identity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.customers.enabled", havingValue = "true")
public class ProfileService {
    private final JdbcClient jdbc;
    public ProfileService(JdbcClient jdbc) { this.jdbc = jdbc; }

    private void requireActive(String uid) {
        var status = jdbc.sql("SELECT status FROM customers.customer_profiles WHERE firebase_uid = ?")
                .param(uid).query(String.class).optional();
        if (status.isPresent() && !status.get().equals("ACTIVE")) {
            throw new ProfileFailure(403, "Your profile is not available. Please contact support.");
        }
    }

    @Transactional(readOnly = true)
    public CustomerProfile read(Identity identity) {
        requireActive(identity.uid());
        return find(identity.uid());
    }

    private CustomerProfile find(String uid) {
        var row = jdbc.sql("SELECT * FROM customers.customer_profiles WHERE firebase_uid = ?")
                .param(uid).query((rs, index) -> new CustomerProfile(rs.getObject("id", UUID.class),
                        rs.getString("display_name"), rs.getString("verified_email"), java.util.Set.of(),
                        rs.getLong("version"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()))
                .optional().orElseThrow(() -> new ProfileFailure(404, "Complete your profile to continue."));
        var roles = new HashSet<>(jdbc.sql("SELECT role FROM customers.customer_roles WHERE customer_id = ?")
                .param(row.id()).query(String.class).list());
        return new CustomerProfile(row.id(), row.displayName(), row.email(), java.util.Set.copyOf(roles),
                row.version(), row.createdAt(), row.updatedAt());
    }

    @Transactional
    public CustomerProfile create(Identity identity, String displayName) {
        requireActive(identity.uid());
        String name = validate(identity, displayName);
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.sql("INSERT INTO customers.customer_profiles (id, firebase_uid, display_name, verified_email, status, version, created_at, updated_at) VALUES (?, ?, ?, ?, 'ACTIVE', 0, ?, ?)")
                .params(id, identity.uid(), name, identity.email(), Timestamp.from(now), Timestamp.from(now)).update();
        jdbc.sql("INSERT INTO customers.customer_roles (customer_id, role) VALUES (?, 'CUSTOMER')").param(id).update();
        audit(id, identity.uid(), "PROFILE_CREATED", 0, now);
        return find(identity.uid());
    }

    @Transactional
    public CustomerProfile update(Identity identity, String displayName, long version) {
        requireActive(identity.uid());
        String name = validate(identity, displayName);
        var existing = find(identity.uid());
        Instant now = Instant.now();
        int changed = jdbc.sql("UPDATE customers.customer_profiles SET display_name = ?, verified_email = ?, version = version + 1, updated_at = ? WHERE firebase_uid = ? AND version = ? AND status = 'ACTIVE'")
                .params(name, identity.email(), Timestamp.from(now), identity.uid(), version).update();
        if (changed == 0) throw new ProfileFailure(409, "Your profile changed. Reload it before saving again.");
        audit(existing.id(), identity.uid(), "PROFILE_UPDATED", version + 1, now);
        return find(identity.uid());
    }

    @Transactional(readOnly = true)
    public long adminCount(Identity identity) {
        var profile = read(identity);
        if (!profile.roles().contains("ADMIN")) throw new ProfileFailure(403, "This action requires an administrator.");
        return jdbc.sql("SELECT COUNT(*) FROM customers.customer_profiles").query(Long.class).single();
    }

    private String validate(Identity identity, String displayName) {
        if (!identity.emailVerified() || identity.email() == null || identity.email().isBlank()) {
            throw new ProfileFailure(403, "A verified email is required.");
        }
        String name = displayName == null ? "" : displayName.strip();
        if (name.length() < 2 || name.length() > 100 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ProfileFailure(400, "Use a name between 2 and 100 characters without control characters.");
        }
        return name;
    }

    private void audit(UUID id, String actor, String action, long version, Instant now) {
        jdbc.sql("INSERT INTO customers.profile_audit (id, customer_id, actor_uid, action, profile_version, occurred_at) VALUES (?, ?, ?, ?, ?, ?)")
                .params(UUID.randomUUID(), id, actor, action, version, Timestamp.from(now)).update();
    }
}
