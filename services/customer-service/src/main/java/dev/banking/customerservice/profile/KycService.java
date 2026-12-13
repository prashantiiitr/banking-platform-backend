package dev.banking.customerservice.profile;

import dev.banking.security.IdentityProvider.Identity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.customers.enabled", havingValue = "true")
public class KycService {
    private final JdbcClient jdbc;

    public KycService(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public KycStatus customerStatus(Identity identity) {
        var profile = customerProfile(identity.uid());
        return jdbc.sql("SELECT status, version, submission_count, customer_note, submitted_at, reviewed_at FROM customers.kyc_cases WHERE customer_id = ?")
                .param(profile.id()).query((rs, row) -> new KycStatus(
                        rs.getString("status"), rs.getLong("version"), rs.getInt("submission_count"),
                        rs.getString("customer_note"), rs.getTimestamp("submitted_at").toInstant(),
                        rs.getTimestamp("reviewed_at") == null ? null : rs.getTimestamp("reviewed_at").toInstant()))
                .optional().orElse(new KycStatus("NOT_STARTED", 0, 0, null, null, null));
    }

    @Transactional(readOnly = true)
    public void requireApproved(Identity identity) {
        var profile = customerProfile(identity.uid());
        String status = jdbc.sql("SELECT status FROM customers.kyc_cases WHERE customer_id = ?")
                .param(profile.id()).query(String.class).optional()
                .orElseThrow(() -> new ProfileFailure(403, "Approved simulated verification is required to open an account."));
        if (!status.equals("APPROVED")) throw new ProfileFailure(403, "Approved simulated verification is required to open an account.");
    }

    @Transactional
    public KycStatus submit(Identity identity, Long expectedVersion, boolean adult, boolean accurate, boolean consent) {
        if (!adult || !accurate || !consent) throw new ProfileFailure(400, "Confirm each declaration before submitting.");
        var profile = customerProfile(identity.uid());
        var current = jdbc.sql("SELECT id, status, version FROM customers.kyc_cases WHERE customer_id = ?")
                .param(profile.id()).query((rs, row) -> new ExistingCase(
                        rs.getObject("id", UUID.class), rs.getString("status"), rs.getLong("version"))).optional();
        Instant now = Instant.now();
        if (current.isEmpty()) {
            if (expectedVersion != null) throw new ProfileFailure(409, "Reload verification status before submitting.");
            UUID id = UUID.randomUUID();
            try {
                jdbc.sql("INSERT INTO customers.kyc_cases (id, customer_id, status, version, submission_count, submitted_at, created_at, updated_at) VALUES (?, ?, 'PENDING_REVIEW', 0, 1, ?, ?, ?)")
                        .params(id, profile.id(), Timestamp.from(now), Timestamp.from(now), Timestamp.from(now)).update();
            } catch (DuplicateKeyException duplicate) {
                throw new ProfileFailure(409, "A verification case already exists. Reload its status.");
            }
            audit(id, identity.uid(), "KYC_SUBMITTED", null, "PENDING_REVIEW", null, now);
            return customerStatus(identity);
        }
        ExistingCase existing = current.get();
        if (!existing.status().equals("NEEDS_INFORMATION")) {
            throw new ProfileFailure(409, "This verification case cannot be submitted again.");
        }
        if (expectedVersion == null) throw new ProfileFailure(400, "Reload your verification case before resubmitting.");
        int changed = jdbc.sql("UPDATE customers.kyc_cases SET status = 'PENDING_REVIEW', version = version + 1, submission_count = submission_count + 1, customer_note = NULL, reviewer_uid = NULL, reviewed_at = NULL, submitted_at = ?, updated_at = ? WHERE id = ? AND version = ? AND status = 'NEEDS_INFORMATION'")
                .params(Timestamp.from(now), Timestamp.from(now), existing.id(), expectedVersion.longValue()).update();
        if (changed == 0) throw new ProfileFailure(409, "This verification case changed. Reload it before submitting again.");
        audit(existing.id(), identity.uid(), "KYC_RESUBMITTED", "NEEDS_INFORMATION", "PENDING_REVIEW", null, now);
        return customerStatus(identity);
    }

    @Transactional(readOnly = true)
    public List<ReviewCase> reviewQueue(Identity identity) {
        requireReviewer(identity.uid());
        return jdbc.sql("SELECT k.id, p.display_name, p.verified_email, k.status, k.version, k.submitted_at FROM customers.kyc_cases k JOIN customers.customer_profiles p ON p.id = k.customer_id WHERE k.status = 'PENDING_REVIEW' ORDER BY k.submitted_at, k.id")
                .query((rs, row) -> new ReviewCase(rs.getObject("id", UUID.class), rs.getString("display_name"),
                        rs.getString("verified_email"), rs.getString("status"), rs.getLong("version"),
                        rs.getTimestamp("submitted_at").toInstant())).list();
    }

    @Transactional
    public ReviewCase decide(Identity reviewer, UUID caseId, String decision, String note, long expectedVersion) {
        requireReviewer(reviewer.uid());
        String target = switch (decision == null ? "" : decision) {
            case "APPROVE" -> "APPROVED";
            case "NEEDS_INFORMATION" -> "NEEDS_INFORMATION";
            case "REJECT" -> "REJECTED";
            default -> throw new ProfileFailure(400, "Choose a supported review decision.");
        };
        String reason = validateNote(note, target.equals("APPROVED"));
        Instant now = Instant.now();
        int changed = jdbc.sql("UPDATE customers.kyc_cases SET status = ?, version = version + 1, customer_note = ?, reviewer_uid = ?, reviewed_at = ?, updated_at = ? WHERE id = ? AND status = 'PENDING_REVIEW' AND version = ?")
                .params(target, reason, reviewer.uid(), Timestamp.from(now), Timestamp.from(now), caseId, expectedVersion).update();
        if (changed == 0) throw new ProfileFailure(409, "This verification case changed or is no longer awaiting review.");
        String action = switch (target) {
            case "APPROVED" -> "KYC_APPROVED";
            case "NEEDS_INFORMATION" -> "KYC_NEEDS_INFORMATION";
            default -> "KYC_REJECTED";
        };
        audit(caseId, reviewer.uid(), action, "PENDING_REVIEW", target, reason, now);
        return jdbc.sql("SELECT k.id, p.display_name, p.verified_email, k.status, k.version, k.submitted_at FROM customers.kyc_cases k JOIN customers.customer_profiles p ON p.id = k.customer_id WHERE k.id = ?")
                .param(caseId).query((rs, row) -> new ReviewCase(rs.getObject("id", UUID.class), rs.getString("display_name"),
                        rs.getString("verified_email"), rs.getString("status"), rs.getLong("version"),
                        rs.getTimestamp("submitted_at").toInstant())).optional()
                .orElseThrow(() -> new ProfileFailure(404, "Verification case not found."));
    }

    private CustomerProfile customerProfile(String uid) {
        var status = jdbc.sql("SELECT status FROM customers.customer_profiles WHERE firebase_uid = ?")
                .param(uid).query(String.class).optional().orElseThrow(() -> new ProfileFailure(404, "Complete your profile before verification."));
        if (!status.equals("ACTIVE")) throw new ProfileFailure(403, "Your profile is not available. Please contact support.");
        return jdbc.sql("SELECT id, display_name, verified_email, version, created_at, updated_at FROM customers.customer_profiles WHERE firebase_uid = ?")
                .param(uid).query((rs, row) -> new CustomerProfile(rs.getObject("id", UUID.class), rs.getString("display_name"),
                        rs.getString("verified_email"), java.util.Set.of(), rs.getLong("version"),
                        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant())).single();
    }

    private void requireReviewer(String uid) {
        var active = jdbc.sql("SELECT status FROM customers.customer_profiles WHERE firebase_uid = ?")
                .param(uid).query(String.class).optional().orElseThrow(() -> new ProfileFailure(403, "This action requires a compliance reviewer."));
        if (!active.equals("ACTIVE")) throw new ProfileFailure(403, "This action requires an active compliance reviewer.");
        boolean allowed = jdbc.sql("SELECT COUNT(*) FROM customers.customer_roles r JOIN customers.customer_profiles p ON p.id = r.customer_id WHERE p.firebase_uid = ? AND r.role IN ('COMPLIANCE_REVIEWER', 'ADMIN')")
                .param(uid).query(Long.class).single() > 0;
        if (!allowed) throw new ProfileFailure(403, "This action requires a compliance reviewer.");
    }

    private String validateNote(String note, boolean optional) {
        String clean = note == null ? "" : note.strip();
        if ((!optional && clean.isBlank()) || clean.length() > 500 || clean.codePoints().anyMatch(Character::isISOControl)) {
            throw new ProfileFailure(400, "Provide a review note of up to 500 characters.");
        }
        return clean.isBlank() ? null : clean;
    }

    private void audit(UUID id, String actor, String action, String from, String to, String reason, Instant now) {
        jdbc.sql("INSERT INTO customers.kyc_audit (id, case_id, actor_uid, action, from_status, to_status, reason, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(UUID.randomUUID(), id, actor, action, from, to, reason, Timestamp.from(now)).update();
    }

    public record KycStatus(String status, long version, int submissionCount, String reviewerNote, Instant submittedAt, Instant reviewedAt) {}
    public record ReviewCase(UUID id, String customerName, String verifiedEmail, String status, long version, Instant submittedAt) {}
    private record ExistingCase(UUID id, String status, long version) {}
}
