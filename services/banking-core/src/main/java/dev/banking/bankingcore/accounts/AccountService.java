package dev.banking.bankingcore.accounts;

import dev.banking.bankingcore.events.OutboxEventWriter;
import dev.banking.security.IdentityProvider.Identity;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class AccountService {
    private static final UUID FUNDING_LEDGER_ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final String OPERATION = "OPEN_DEMO_INR_ACCOUNT_V1";
    private static final String FINGERPRINT = "ef3ce2428e44fd1c4b4d52075f1c06258cefb1fe0c9030a5e4b8b06dffaa44b3";
    private static final BigDecimal OPENING_CREDIT = new BigDecimal("10000.00");
    private final JdbcClient jdbc;
    private final OutboxEventWriter outbox;

    public AccountService(JdbcClient jdbc, OutboxEventWriter outbox) { this.jdbc = jdbc; this.outbox = outbox; }

    @Transactional(readOnly = true)
    public AccountSummary findMine(Identity identity) {
        return jdbc.sql("SELECT a.id, a.public_reference, a.currency, a.status, a.booked_balance, a.booked_balance - COALESCE((SELECT SUM(h.amount) FROM banking.transfer_holds h WHERE h.account_id = a.id AND h.status = 'ACTIVE'), 0) - COALESCE((SELECT SUM(ph.amount) FROM banking.simulated_payment_holds ph WHERE ph.account_id = a.id AND ph.status = 'ACTIVE'), 0) AS available_balance, a.version, a.opened_at FROM banking.customer_accounts a WHERE a.owner_uid = ?")
                .param(identity.uid()).query((rs, row) -> new AccountSummary(rs.getObject("id", UUID.class),
                        rs.getString("public_reference"), rs.getString("currency"), rs.getString("status"),
                        money(rs.getBigDecimal("booked_balance")), money(rs.getBigDecimal("available_balance")),
                        rs.getLong("version"), rs.getTimestamp("opened_at").toInstant()))
                .optional().orElseThrow(() -> new BankingFailure(404, "No account has been opened for this profile."));
    }

    @Transactional
    public AccountSummary openDemoAccount(Identity identity, UUID idempotencyKey) {
        if (!identity.emailVerified() || identity.email() == null || identity.email().isBlank()) {
            throw new BankingFailure(403, "A verified email is required to open an account.");
        }
        Instant now = Instant.now();
        jdbc.sql("INSERT INTO banking.account_openings (owner_uid, account_id, created_at) VALUES (?, NULL, ?) ON CONFLICT (owner_uid) DO NOTHING")
                .params(identity.uid(), Timestamp.from(now)).update();
        jdbc.sql("SELECT owner_uid FROM banking.account_openings WHERE owner_uid = ? FOR UPDATE")
                .param(identity.uid()).query(String.class).single();

        var existing = jdbc.sql("SELECT id FROM banking.customer_accounts WHERE owner_uid = ?")
                .param(identity.uid()).query(UUID.class).optional();
        if (existing.isPresent()) return findById(existing.get());

        jdbc.sql("INSERT INTO banking.idempotency_keys (owner_uid, operation, idempotency_key, request_fingerprint, account_id, created_at) VALUES (?, ?, ?, ?, NULL, ?) ON CONFLICT (owner_uid, operation, idempotency_key) DO NOTHING")
                .params(identity.uid(), OPERATION, idempotencyKey, FINGERPRINT, Timestamp.from(now)).update();
        var replay = jdbc.sql("SELECT request_fingerprint, account_id FROM banking.idempotency_keys WHERE owner_uid = ? AND operation = ? AND idempotency_key = ? FOR UPDATE")
                .params(identity.uid(), OPERATION, idempotencyKey)
                .query((rs, row) -> new Idempotency(rs.getString("request_fingerprint"), rs.getObject("account_id", UUID.class))).single();
        if (!replay.fingerprint().equals(FINGERPRINT)) throw new BankingFailure(409, "This idempotency key was used for a different request.");
        if (replay.accountId() != null) return findById(replay.accountId());

        UUID accountId = UUID.randomUUID();
        UUID liabilityLedgerId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        String reference = "DEMO-" + accountId.toString().replace("-", "").substring(0, 18).toUpperCase(java.util.Locale.ROOT);
        jdbc.sql("INSERT INTO banking.customer_accounts (id, owner_uid, public_reference, currency, status, booked_balance, version, opened_at) VALUES (?, ?, ?, 'INR', 'ACTIVE', 0.00, 0, ?)")
                .params(accountId, identity.uid(), reference, Timestamp.from(now)).update();
        jdbc.sql("INSERT INTO banking.ledger_accounts (id, account_code, owner_account_id, account_type, normal_side, currency, created_at) VALUES (?, ?, ?, 'LIABILITY', 'CREDIT', 'INR', ?)")
                .params(liabilityLedgerId, "CUSTOMER_LIABILITY_" + accountId, accountId, Timestamp.from(now)).update();
        jdbc.sql("INSERT INTO banking.ledger_balances (ledger_account_id, debit_positive_balance, updated_at) VALUES (?, 0.00, ?)")
                .params(liabilityLedgerId, Timestamp.from(now)).update();
        jdbc.sql("INSERT INTO banking.journals (id, journal_type, reference_key, description, currency, total_amount, posted_at) VALUES (?, 'DEMO_OPENING_FUNDING', ?, 'Synthetic demo opening credit', 'INR', ?, ?)")
                .params(journalId, "account-opening:" + accountId, OPENING_CREDIT, Timestamp.from(now)).update();
        jdbc.sql("INSERT INTO banking.journal_postings (journal_id, line_number, ledger_account_id, direction, amount, currency) VALUES (?, 1, ?, 'DEBIT', ?, 'INR'), (?, 2, ?, 'CREDIT', ?, 'INR')")
                .params(journalId, FUNDING_LEDGER_ACCOUNT, OPENING_CREDIT, journalId, liabilityLedgerId, OPENING_CREDIT).update();
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance + ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(OPENING_CREDIT, Timestamp.from(now), FUNDING_LEDGER_ACCOUNT).update();
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance - ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(OPENING_CREDIT, Timestamp.from(now), liabilityLedgerId).update();
        jdbc.sql("UPDATE banking.customer_accounts SET booked_balance = booked_balance + ?, version = version + 1 WHERE id = ?")
                .params(OPENING_CREDIT, accountId).update();
        jdbc.sql("UPDATE banking.account_openings SET account_id = ? WHERE owner_uid = ?")
                .params(accountId, identity.uid()).update();
        jdbc.sql("UPDATE banking.idempotency_keys SET account_id = ? WHERE owner_uid = ? AND operation = ? AND idempotency_key = ?")
                .params(accountId, identity.uid(), OPERATION, idempotencyKey).update();
        jdbc.sql("INSERT INTO banking.audit_events (id, owner_uid, account_id, journal_id, action, occurred_at) VALUES (?, ?, ?, ?, 'DEMO_ACCOUNT_OPENED', ?)")
                .params(UUID.randomUUID(), identity.uid(), accountId, journalId, Timestamp.from(now)).update();
        outbox.appendAccountOpened(accountId, 1, reference, money(OPENING_CREDIT), "INR");
        return findById(accountId);
    }

    private AccountSummary findById(UUID id) {
        return jdbc.sql("SELECT a.id, a.public_reference, a.currency, a.status, a.booked_balance, a.booked_balance - COALESCE((SELECT SUM(h.amount) FROM banking.transfer_holds h WHERE h.account_id = a.id AND h.status = 'ACTIVE'), 0) - COALESCE((SELECT SUM(ph.amount) FROM banking.simulated_payment_holds ph WHERE ph.account_id = a.id AND ph.status = 'ACTIVE'), 0) AS available_balance, a.version, a.opened_at FROM banking.customer_accounts a WHERE a.id = ?")
                .param(id).query((rs, row) -> new AccountSummary(rs.getObject("id", UUID.class),
                        rs.getString("public_reference"), rs.getString("currency"), rs.getString("status"),
                        money(rs.getBigDecimal("booked_balance")), money(rs.getBigDecimal("available_balance")),
                        rs.getLong("version"), rs.getTimestamp("opened_at").toInstant())).single();
    }

    private static String money(BigDecimal amount) { return amount.setScale(2).toPlainString(); }
    private record Idempotency(String fingerprint, UUID accountId) {}
    public record AccountSummary(UUID id, String reference, String currency, String status,
            String bookedBalance, String availableBalance, long version, Instant openedAt) {}
}
