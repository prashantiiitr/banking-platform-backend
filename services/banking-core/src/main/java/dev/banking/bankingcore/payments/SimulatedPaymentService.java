package dev.banking.bankingcore.payments;

import dev.banking.bankingcore.accounts.BankingFailure;
import dev.banking.bankingcore.events.OutboxEventWriter;
import dev.banking.security.IdentityProvider.Identity;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Demo-only outbound payment flows with explainable rules and no external provider calls. */
@Service
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class SimulatedPaymentService {
    private static final UUID SETTLEMENT_LEDGER = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final BigDecimal MAX_PAYMENT = new BigDecimal("10000.00");
    private final JdbcClient jdbc;
    private final OutboxEventWriter outbox;

    public SimulatedPaymentService(JdbcClient jdbc, OutboxEventWriter outbox) { this.jdbc = jdbc; this.outbox = outbox; }

    @Transactional
    public Payment submit(Identity identity, String channel, String counterpartyText, BigDecimal amount, UUID key) {
        if (!identity.emailVerified()) throw new BankingFailure(403, "A verified account is required for simulated payments.");
        if (!channel.equals("EXTERNAL_TRANSFER") && !channel.equals("CHEQUE")) throw new BankingFailure(400, "Choose an external transfer or cheque.");
        if (amount == null || amount.scale() > 2 || amount.compareTo(BigDecimal.ONE) < 0 || amount.compareTo(MAX_PAYMENT) > 0)
            throw new BankingFailure(400, "Simulated payments must be between INR 1.00 and INR 10,000.00.");
        amount = amount.setScale(2);
        String counterparty = cleanCounterparty(counterpartyText);
        var account = jdbc.sql("SELECT id, status, currency, booked_balance FROM banking.customer_accounts WHERE owner_uid = ? FOR UPDATE")
                .param(identity.uid()).query((rs, row) -> new Account(rs.getObject("id", UUID.class), rs.getString("status"),
                        rs.getString("currency"), rs.getBigDecimal("booked_balance"))).optional()
                .orElseThrow(() -> new BankingFailure(404, "Open a demo account before using simulated payments."));
        if (!account.status().equals("ACTIVE")) throw new BankingFailure(403, "An active demo account is required.");

        String fingerprint = fingerprint(channel, counterparty, amount);
        var prior = jdbc.sql("SELECT id, request_fingerprint FROM banking.simulated_payments WHERE owner_uid = ? AND idempotency_key = ? FOR UPDATE")
                .params(identity.uid(), key).query((rs, row) -> new Idempotency(rs.getObject("id", UUID.class), rs.getString("request_fingerprint"))).optional();
        if (prior.isPresent()) {
            if (!prior.get().fingerprint().equals(fingerprint)) throw new BankingFailure(409, "This idempotency key was used with different payment details.");
            return payment(prior.get().id(), identity.uid());
        }

        Instant now = Instant.now();
        Instant dayStart = now.minus(24, ChronoUnit.HOURS);
        var recent = jdbc.sql("SELECT COUNT(*), COALESCE(SUM(amount), 0.00) FROM (SELECT amount, created_at FROM banking.simulated_payments WHERE account_id = ? AND status <> 'REJECTED' UNION ALL SELECT amount, created_at FROM banking.transfers WHERE sender_account_id = ? AND status <> 'REJECTED') activity WHERE created_at >= ?")
                .params(account.id(), account.id(), Timestamp.from(dayStart)).query((rs, row) -> new Velocity(rs.getLong(1), rs.getBigDecimal(2))).single();
        int score = 0;
        StringBuilder reasons = new StringBuilder();
        if (amount.compareTo(new BigDecimal("2000.00")) >= 0) { score += 35; reasons.append("LARGE_AMOUNT,"); }
        if (recent.count() >= 3) { score += 20; reasons.append("HIGH_24H_FREQUENCY,"); }
        if (recent.amount().add(amount).compareTo(new BigDecimal("5000.00")) > 0) { score += 25; reasons.append("HIGH_24H_VALUE,"); }
        boolean seen = jdbc.sql("SELECT COUNT(*) FROM banking.simulated_payments WHERE account_id = ? AND lower(counterparty) = lower(?) AND status <> 'REJECTED'")
                .params(account.id(), counterparty).query(Long.class).single() > 0;
        if (!seen) { score += 10; reasons.append("NEW_COUNTERPARTY,"); }
        if (channel.equals("CHEQUE")) { score += 20; reasons.append("CHEQUE_REQUIRES_CLEARANCE,"); }
        score = Math.min(score, 100);
        String band = score >= 60 ? "HIGH" : score >= 35 ? "REVIEW" : "LOW";
        boolean review = channel.equals("CHEQUE") || score >= 35;
        BigDecimal activeHolds = jdbc.sql("SELECT COALESCE(SUM(amount), 0.00) FROM banking.transfer_holds WHERE account_id = ? AND status = 'ACTIVE'")
                .param(account.id()).query(BigDecimal.class).single();
        BigDecimal paymentHolds = jdbc.sql("SELECT COALESCE(SUM(amount), 0.00) FROM banking.simulated_payment_holds WHERE account_id = ? AND status = 'ACTIVE'")
                .param(account.id()).query(BigDecimal.class).single();
        if (account.bookedBalance().subtract(activeHolds).subtract(paymentHolds).compareTo(amount) < 0)
            throw new BankingFailure(409, "There is not enough available demo balance.");

        UUID id = UUID.randomUUID();
        String reference = (channel.equals("CHEQUE") ? "CHQ-" : "EXT-") + id.toString().replace("-", "").substring(0, 18).toUpperCase(java.util.Locale.ROOT);
        String status = review ? "PENDING_REVIEW" : "SETTLED";
        UUID journalId = review ? null : UUID.randomUUID();
        jdbc.sql("INSERT INTO banking.simulated_payments (id, receipt_reference, owner_uid, account_id, channel, counterparty, amount, risk_score, risk_band, risk_reasons, status, version, idempotency_key, request_fingerprint, journal_id, created_at, completed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?)")
                .params(id, reference, identity.uid(), account.id(), channel, counterparty, amount, score, band,
                        reasons.isEmpty() ? "NO_RULES_TRIGGERED" : reasons.substring(0, reasons.length() - 1), status, key,
                        fingerprint, journalId, Timestamp.from(now), review ? null : Timestamp.from(now)).update();
        audit(id, identity.uid(), "PAYMENT_SUBMITTED", null, status, now);
        if (review) {
            jdbc.sql("INSERT INTO banking.simulated_payment_holds (id, payment_id, account_id, amount, status, created_at, updated_at) VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?)")
                    .params(UUID.randomUUID(), id, account.id(), amount, Timestamp.from(now), Timestamp.from(now)).update();
        } else {
            post(id, journalId, identity.uid(), account.id(), amount, now);
            audit(id, identity.uid(), "PAYMENT_SETTLED", null, "SETTLED", now);
        }
        outbox.appendPaymentEvent(id, 0, reference, money(amount), "INR", status);
        return payment(id, identity.uid());
    }

    @Transactional(readOnly = true)
    public List<Payment> mine(Identity identity) {
        return jdbc.sql("SELECT id FROM banking.simulated_payments WHERE owner_uid = ? ORDER BY created_at DESC LIMIT 50")
                .param(identity.uid()).query(UUID.class).list().stream().map(id -> payment(id, identity.uid())).toList();
    }

    @Transactional(readOnly = true)
    public List<ReviewItem> reviewQueue() {
        return jdbc.sql("SELECT p.id, p.receipt_reference, a.public_reference, p.channel, p.counterparty, p.amount, p.risk_score, p.risk_band, p.risk_reasons, p.version, p.created_at FROM banking.simulated_payments p JOIN banking.customer_accounts a ON a.id = p.account_id WHERE p.status = 'PENDING_REVIEW' ORDER BY p.risk_score DESC, p.created_at LIMIT 50")
                .query((rs, row) -> new ReviewItem(rs.getObject("id", UUID.class), rs.getString("receipt_reference"),
                        rs.getString("public_reference"), rs.getString("channel"), rs.getString("counterparty"),
                        money(rs.getBigDecimal("amount")), rs.getInt("risk_score"), rs.getString("risk_band"),
                        rs.getString("risk_reasons"), rs.getLong("version"), rs.getTimestamp("created_at").toInstant())).list();
    }

    @Transactional(readOnly = true)
    public List<ReviewItem> riskSignals() {
        return jdbc.sql("SELECT p.id, p.receipt_reference, a.public_reference, p.channel, p.counterparty, p.amount, p.risk_score, p.risk_band, p.risk_reasons, p.version, p.created_at FROM banking.simulated_payments p JOIN banking.customer_accounts a ON a.id = p.account_id WHERE p.risk_score > 0 ORDER BY p.created_at DESC LIMIT 100")
                .query((rs, row) -> new ReviewItem(rs.getObject("id", UUID.class), rs.getString("receipt_reference"),
                        rs.getString("public_reference"), rs.getString("channel"), rs.getString("counterparty"),
                        money(rs.getBigDecimal("amount")), rs.getInt("risk_score"), rs.getString("risk_band"),
                        rs.getString("risk_reasons"), rs.getLong("version"), rs.getTimestamp("created_at").toInstant())).list();
    }

    @Transactional
    public Payment decide(Identity reviewer, UUID id, String decision, String note, long version) {
        var row = jdbc.sql("SELECT owner_uid, account_id, amount, status, version, receipt_reference FROM banking.simulated_payments WHERE id = ? FOR UPDATE")
                .param(id).query((rs, n) -> new DecisionRow(rs.getString("owner_uid"), rs.getObject("account_id", UUID.class),
                        rs.getBigDecimal("amount"), rs.getString("status"), rs.getLong("version"), rs.getString("receipt_reference"))).optional()
                .orElseThrow(() -> new BankingFailure(404, "Simulated payment was not found."));
        if (!row.status().equals("PENDING_REVIEW") || row.version() != version) throw new BankingFailure(409, "This payment changed or is no longer awaiting review.");
        if (reviewer.uid().equals(row.ownerUid())) throw new BankingFailure(403, "A different staff member must review the payment.");
        if (!decision.equals("APPROVE") && !decision.equals("REJECT")) throw new BankingFailure(400, "Choose approve or reject.");
        String cleanNote = note == null ? "" : note.strip();
        if (cleanNote.length() > 300 || cleanNote.codePoints().anyMatch(Character::isISOControl)) throw new BankingFailure(400, "Review note must be at most 300 characters.");
        jdbc.sql("SELECT id FROM banking.customer_accounts WHERE id = ? FOR UPDATE").param(row.accountId()).query(UUID.class).single();
        UUID holdId = jdbc.sql("SELECT id FROM banking.simulated_payment_holds WHERE payment_id = ? AND status = 'ACTIVE' FOR UPDATE")
                .param(id).query(UUID.class).optional().orElseThrow(() -> new BankingFailure(409, "The reserved funds are no longer available."));
        Instant now = Instant.now();
        if (decision.equals("APPROVE")) {
            UUID journalId = UUID.randomUUID();
            post(id, journalId, reviewer.uid(), row.accountId(), row.amount(), now);
            jdbc.sql("UPDATE banking.simulated_payment_holds SET status = 'CONSUMED', updated_at = ? WHERE id = ?")
                    .params(Timestamp.from(now), holdId).update();
            jdbc.sql("UPDATE banking.simulated_payments SET status = 'SETTLED', version = version + 1, journal_id = ?, reviewer_uid = ?, reviewer_note = ?, reviewed_at = ?, completed_at = ? WHERE id = ? AND version = ?")
                    .params(journalId, reviewer.uid(), cleanNote, Timestamp.from(now), Timestamp.from(now), id, version).update();
            audit(id, reviewer.uid(), "PAYMENT_SETTLED", "PENDING_REVIEW", "SETTLED", now);
            outbox.appendPaymentEvent(id, version + 1, row.reference(), money(row.amount()), "INR", "SETTLED");
        } else {
            jdbc.sql("UPDATE banking.simulated_payment_holds SET status = 'RELEASED', updated_at = ? WHERE id = ?")
                    .params(Timestamp.from(now), holdId).update();
            jdbc.sql("UPDATE banking.simulated_payments SET status = 'REJECTED', version = version + 1, reviewer_uid = ?, reviewer_note = ?, reviewed_at = ? WHERE id = ? AND version = ?")
                    .params(reviewer.uid(), cleanNote, Timestamp.from(now), id, version).update();
            audit(id, reviewer.uid(), "PAYMENT_REJECTED", "PENDING_REVIEW", "REJECTED", now);
            outbox.appendPaymentEvent(id, version + 1, row.reference(), money(row.amount()), "INR", "REJECTED");
        }
        return payment(id, row.ownerUid());
    }

    private Payment payment(UUID id, String owner) {
        return jdbc.sql("SELECT id, receipt_reference, channel, counterparty, amount, risk_score, risk_band, risk_reasons, status, version, created_at, completed_at, reviewer_note FROM banking.simulated_payments WHERE id = ? AND owner_uid = ?")
                .params(id, owner).query((rs, n) -> new Payment(rs.getObject("id", UUID.class), rs.getString("receipt_reference"),
                        rs.getString("channel"), rs.getString("counterparty"), money(rs.getBigDecimal("amount")), rs.getInt("risk_score"),
                        rs.getString("risk_band"), rs.getString("risk_reasons"), rs.getString("status"), rs.getLong("version"),
                        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(), rs.getString("reviewer_note"))).single();
    }

    private void post(UUID id, UUID journalId, String actor, UUID accountId, BigDecimal amount, Instant now) {
        UUID customerLedger = jdbc.sql("SELECT id FROM banking.ledger_accounts WHERE owner_account_id = ? AND account_type = 'LIABILITY'")
                .param(accountId).query(UUID.class).single();
        jdbc.sql("INSERT INTO banking.journals (id, journal_type, reference_key, description, currency, total_amount, posted_at) VALUES (?, 'PAYMENT_SIMULATION', ?, 'Synthetic external payment settlement', 'INR', ?, ?)")
                .params(journalId, "simulated-payment:" + id, amount, Timestamp.from(now)).update();
        jdbc.sql("INSERT INTO banking.journal_postings (journal_id, line_number, ledger_account_id, direction, amount, currency) VALUES (?, 1, ?, 'DEBIT', ?, 'INR'), (?, 2, ?, 'CREDIT', ?, 'INR')")
                .params(journalId, customerLedger, amount, journalId, SETTLEMENT_LEDGER, amount).update();
        int changed = jdbc.sql("UPDATE banking.customer_accounts SET booked_balance = booked_balance - ?, version = version + 1 WHERE id = ? AND status = 'ACTIVE' AND booked_balance >= ?")
                .params(amount, accountId, amount).update();
        if (changed != 1) throw new BankingFailure(409, "Available demo funds changed before settlement.");
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance + ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(amount, Timestamp.from(now), customerLedger).update();
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance - ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(amount, Timestamp.from(now), SETTLEMENT_LEDGER).update();
    }

    private void audit(UUID id, String actor, String action, String from, String to, Instant now) {
        jdbc.sql("INSERT INTO banking.simulated_payment_audit (id, payment_id, actor_uid, action, from_status, to_status, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(UUID.randomUUID(), id, actor, action, from, to, Timestamp.from(now)).update();
    }
    private static String cleanCounterparty(String value) {
        String clean = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (clean.length() < 2 || clean.length() > 80 || clean.codePoints().anyMatch(Character::isISOControl)) throw new BankingFailure(400, "Enter a counterparty name between 2 and 80 characters.");
        return clean;
    }
    private static String fingerprint(String channel, String counterparty, BigDecimal amount) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((channel + "|" + counterparty.toLowerCase(java.util.Locale.ROOT) + "|" + amount.toPlainString() + "|INR").getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String money(BigDecimal value) { return value.setScale(2).toPlainString(); }
    private record Account(UUID id, String status, String currency, BigDecimal bookedBalance) {}
    private record Velocity(long count, BigDecimal amount) {}
    private record Idempotency(UUID id, String fingerprint) {}
    private record DecisionRow(String ownerUid, UUID accountId, BigDecimal amount, String status, long version, String reference) {}
    public record Payment(UUID id, String receiptReference, String channel, String counterparty, String amount,
            int riskScore, String riskBand, String riskReasons, String status, long version, Instant createdAt,
            Instant completedAt, String reviewerNote) {}
    public record ReviewItem(UUID id, String receiptReference, String accountReference, String channel, String counterparty,
            String amount, int riskScore, String riskBand, String riskReasons, long version, Instant createdAt) {}
}
