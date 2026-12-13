package dev.banking.bankingcore.transfers;

import dev.banking.bankingcore.accounts.BankingFailure;
import dev.banking.bankingcore.events.OutboxEventWriter;
import dev.banking.security.IdentityProvider.Identity;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class TransferService {
    private static final String OPERATION = "INTERNAL_TRANSFER_V1";
    private static final BigDecimal MIN_TRANSFER = new BigDecimal("1.00");
    private static final BigDecimal MAX_TRANSFER = new BigDecimal("10000.00");
    private static final BigDecimal DAILY_LIMIT = new BigDecimal("20000.00");
    private static final BigDecimal APPROVAL_THRESHOLD = new BigDecimal("5000.00");
    private final JdbcClient jdbc;
    private final OutboxEventWriter outbox;

    public TransferService(JdbcClient jdbc, OutboxEventWriter outbox) { this.jdbc = jdbc; this.outbox = outbox; }

    @Transactional
    public TransferReceipt submit(Identity identity, UUID beneficiaryId, String amountText, UUID idempotencyKey) {
        BigDecimal amount = parseAmount(amountText);
        UUID senderId = jdbc.sql("SELECT id FROM banking.customer_accounts WHERE owner_uid = ? AND status = 'ACTIVE'")
                .param(identity.uid()).query(UUID.class).optional()
                .orElseThrow(() -> new BankingFailure(403, "An active demo account is required to send a transfer."));
        UUID recipientId = jdbc.sql("SELECT recipient_account_id FROM banking.beneficiaries WHERE id = ? AND owner_uid = ? AND status = 'ACTIVE'")
                .params(beneficiaryId, identity.uid()).query(UUID.class).optional()
                .orElseThrow(() -> new BankingFailure(404, "Choose one of your active beneficiaries."));
        if (senderId.equals(recipientId)) throw new BankingFailure(400, "Transfers to the same account are not allowed.");

        List<LockedAccount> locked = jdbc.sql("SELECT id, status, currency, booked_balance FROM banking.customer_accounts WHERE id IN (?, ?) ORDER BY id FOR UPDATE")
                .params(senderId, recipientId).query((rs, row) -> new LockedAccount(
                        rs.getObject("id", UUID.class), rs.getString("status"), rs.getString("currency"), rs.getBigDecimal("booked_balance"))).list();
        if (locked.size() != 2) throw new BankingFailure(404, "One of the demo accounts is no longer available.");
        LockedAccount sender = locked.stream().filter(row -> row.id().equals(senderId)).findFirst().orElseThrow();
        LockedAccount recipient = locked.stream().filter(row -> row.id().equals(recipientId)).findFirst().orElseThrow();
        if (!sender.status().equals("ACTIVE")) throw new BankingFailure(409, "Your account cannot send transfers right now.");
        if (!recipient.status().equals("ACTIVE")) throw new BankingFailure(409, "That beneficiary cannot receive transfers right now.");
        if (!sender.currency().equals(recipient.currency())) throw new BankingFailure(400, "Transfers must use the same currency.");

        String fingerprint = fingerprint(beneficiaryId, amount);
        Instant now = Instant.now();
        jdbc.sql("INSERT INTO banking.transfer_idempotency (owner_uid, operation, idempotency_key, request_fingerprint, transfer_id, created_at) VALUES (?, ?, ?, ?, NULL, ?) ON CONFLICT (owner_uid, operation, idempotency_key) DO NOTHING")
                .params(identity.uid(), OPERATION, idempotencyKey, fingerprint, Timestamp.from(now)).update();
        Idempotency replay = jdbc.sql("SELECT request_fingerprint, transfer_id FROM banking.transfer_idempotency WHERE owner_uid = ? AND operation = ? AND idempotency_key = ? FOR UPDATE")
                .params(identity.uid(), OPERATION, idempotencyKey)
                .query((rs, row) -> new Idempotency(rs.getString("request_fingerprint"), rs.getObject("transfer_id", UUID.class))).single();
        if (!replay.fingerprint().equals(fingerprint)) throw new BankingFailure(409, "This idempotency key was already used for a different transfer.");
        if (replay.transferId() != null) return receiptForSender(replay.transferId(), identity.uid());

        Instant dayStart = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
        BigDecimal sentToday = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM banking.transfers WHERE sender_account_id = ? AND created_at >= ? AND status <> 'REJECTED'")
                .params(senderId, Timestamp.from(dayStart)).query(BigDecimal.class).single();
        if (sentToday.add(amount).compareTo(DAILY_LIMIT) > 0)
            throw new BankingFailure(429, "This transfer would exceed the daily demo limit of INR 20,000.00.");
        BigDecimal held = jdbc.sql("SELECT COALESCE((SELECT SUM(amount) FROM banking.transfer_holds WHERE account_id = ? AND status = 'ACTIVE'), 0) + COALESCE((SELECT SUM(amount) FROM banking.simulated_payment_holds WHERE account_id = ? AND status = 'ACTIVE'), 0)")
                .params(senderId, senderId).query(BigDecimal.class).single();
        BigDecimal available = sender.bookedBalance().subtract(held);
        if (available.compareTo(amount) < 0) throw new BankingFailure(409, "There is not enough available balance for this transfer.");

        UUID transferId = UUID.randomUUID();
        String reference = "TRF-" + transferId.toString().replace("-", "").substring(0, 18).toUpperCase(java.util.Locale.ROOT);
        boolean needsApproval = amount.compareTo(APPROVAL_THRESHOLD) > 0;
        String status = needsApproval ? "PENDING_APPROVAL" : "COMPLETED";
        UUID journalId = needsApproval ? null : UUID.randomUUID();
        Instant completedAt = needsApproval ? null : now;
        if (journalId != null) createJournal(journalId, transferId, senderId, recipientId, amount, now);

        jdbc.sql("INSERT INTO banking.transfers (id, receipt_reference, sender_account_id, recipient_account_id, beneficiary_id, created_by_uid, amount, currency, status, version, journal_id, created_at, completed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?)")
                .params(transferId, reference, senderId, recipientId, beneficiaryId, identity.uid(), amount,
                        sender.currency(), status, journalId, Timestamp.from(now), completedAt == null ? null : Timestamp.from(completedAt)).update();
        audit(transferId, identity.uid(), "TRANSFER_SUBMITTED", null, status, now);
        if (needsApproval) {
            jdbc.sql("INSERT INTO banking.transfer_holds (id, transfer_id, account_id, amount, status, created_at, updated_at) VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?)")
                    .params(UUID.randomUUID(), transferId, senderId, amount, Timestamp.from(now), Timestamp.from(now)).update();
        } else {
            applyLedgerMovement(transferId, journalId, senderId, recipientId, amount, now);
            audit(transferId, identity.uid(), "TRANSFER_POSTED", null, "COMPLETED", now);
        }
        jdbc.sql("UPDATE banking.transfer_idempotency SET transfer_id = ? WHERE owner_uid = ? AND operation = ? AND idempotency_key = ?")
                .params(transferId, identity.uid(), OPERATION, idempotencyKey).update();
        outbox.appendTransferEvent(transferId, 0, reference, money(amount), sender.currency(), status);
        return receiptForSender(transferId, identity.uid());
    }

    @Transactional(readOnly = true)
    public List<TransferReceipt> history(Identity identity) {
        UUID accountId = accountId(identity.uid());
        return jdbc.sql("SELECT t.id, t.receipt_reference, CASE WHEN t.sender_account_id = ? THEN 'SENT' ELSE 'RECEIVED' END AS direction, CASE WHEN t.sender_account_id = ? THEN recipient.public_reference ELSE sender.public_reference END AS counterparty_reference, t.amount, t.currency, t.status, t.version, t.created_at, t.completed_at FROM banking.transfers t JOIN banking.customer_accounts sender ON sender.id = t.sender_account_id JOIN banking.customer_accounts recipient ON recipient.id = t.recipient_account_id WHERE t.sender_account_id = ? OR (t.recipient_account_id = ? AND t.status = 'COMPLETED') ORDER BY t.created_at DESC LIMIT 50")
                .params(accountId, accountId, accountId, accountId).query(this::receipt).list();
    }

    @Transactional(readOnly = true)
    public List<ReviewItem> reviewQueue() {
        return jdbc.sql("SELECT t.id, t.receipt_reference, s.public_reference AS sender_reference, r.public_reference AS recipient_reference, t.amount, t.currency, t.status, t.version, t.created_at FROM banking.transfers t JOIN banking.customer_accounts s ON s.id = t.sender_account_id JOIN banking.customer_accounts r ON r.id = t.recipient_account_id WHERE t.status = 'PENDING_APPROVAL' ORDER BY t.created_at, t.id LIMIT 50")
                .query((rs, row) -> new ReviewItem(rs.getObject("id", UUID.class), rs.getString("receipt_reference"),
                        rs.getString("sender_reference"), rs.getString("recipient_reference"),
                        money(rs.getBigDecimal("amount")), rs.getString("currency"), rs.getString("status"),
                        rs.getLong("version"), rs.getTimestamp("created_at").toInstant())).list();
    }

    @Transactional
    public ReviewItem decide(Identity reviewer, UUID transferId, String decision, String note, long expectedVersion) {
        TransferRow transfer = jdbc.sql("SELECT id, receipt_reference, sender_account_id, recipient_account_id, created_by_uid, amount, currency, status, version, created_at FROM banking.transfers WHERE id = ? FOR UPDATE")
                .param(transferId).query((rs, row) -> new TransferRow(rs.getObject("id", UUID.class),
                        rs.getString("receipt_reference"), rs.getObject("sender_account_id", UUID.class),
                        rs.getObject("recipient_account_id", UUID.class), rs.getString("created_by_uid"),
                        rs.getBigDecimal("amount"), rs.getString("currency"), rs.getString("status"),
                        rs.getLong("version"), rs.getTimestamp("created_at").toInstant())).optional()
                .orElseThrow(() -> new BankingFailure(404, "Transfer review item not found."));
        if (!transfer.status().equals("PENDING_APPROVAL") || transfer.version() != expectedVersion)
            throw new BankingFailure(409, "This transfer has changed or is no longer awaiting review.");
        if (reviewer.uid().equals(transfer.createdByUid())) throw new BankingFailure(403, "A different staff member must review this transfer.");
        if (!decision.equals("APPROVE") && !decision.equals("REJECT")) throw new BankingFailure(400, "Choose approve or reject.");
        String cleanNote = validateReviewNote(note, decision.equals("APPROVE"));
        List<LockedAccount> accounts = lockAccounts(transfer.senderId(), transfer.recipientId());
        Instant now = Instant.now();
        UUID holdId = jdbc.sql("SELECT id FROM banking.transfer_holds WHERE transfer_id = ? AND status = 'ACTIVE' FOR UPDATE")
                .param(transferId).query(UUID.class).optional()
                .orElseThrow(() -> new BankingFailure(409, "The reserved funds are no longer available."));
        if (decision.equals("APPROVE")) {
            LockedAccount sender = getAccount(accounts, transfer.senderId());
            LockedAccount recipient = getAccount(accounts, transfer.recipientId());
            if (!sender.status().equals("ACTIVE") || !recipient.status().equals("ACTIVE"))
                throw new BankingFailure(409, "Both accounts must be active to approve this transfer.");
            UUID journalId = UUID.randomUUID();
            createJournal(journalId, transferId, transfer.senderId(), transfer.recipientId(), transfer.amount(), now);
            applyLedgerMovement(transferId, journalId, transfer.senderId(), transfer.recipientId(), transfer.amount(), now);
            jdbc.sql("UPDATE banking.transfer_holds SET status = 'CONSUMED', updated_at = ? WHERE id = ?")
                    .params(Timestamp.from(now), holdId).update();
            jdbc.sql("UPDATE banking.transfers SET status = 'COMPLETED', journal_id = ?, completed_at = ?, version = version + 1 WHERE id = ? AND version = ? AND status = 'PENDING_APPROVAL'")
                    .params(journalId, Timestamp.from(now), transferId, expectedVersion).update();
            jdbc.sql("INSERT INTO banking.transfer_approvals (id, transfer_id, reviewer_uid, decision, note, decided_at) VALUES (?, ?, ?, 'APPROVE', ?, ?)")
                    .params(UUID.randomUUID(), transferId, reviewer.uid(), cleanNote, Timestamp.from(now)).update();
            audit(transferId, reviewer.uid(), "TRANSFER_APPROVED", "PENDING_APPROVAL", "COMPLETED", now);
            audit(transferId, reviewer.uid(), "TRANSFER_POSTED", "PENDING_APPROVAL", "COMPLETED", now);
            outbox.appendTransferEvent(transferId, expectedVersion + 1, transfer.reference(), money(transfer.amount()), transfer.currency(), "COMPLETED");
        } else {
            jdbc.sql("UPDATE banking.transfer_holds SET status = 'RELEASED', updated_at = ? WHERE id = ?")
                    .params(Timestamp.from(now), holdId).update();
            jdbc.sql("UPDATE banking.transfers SET status = 'REJECTED', version = version + 1 WHERE id = ? AND version = ? AND status = 'PENDING_APPROVAL'")
                    .params(transferId, expectedVersion).update();
            jdbc.sql("INSERT INTO banking.transfer_approvals (id, transfer_id, reviewer_uid, decision, note, decided_at) VALUES (?, ?, ?, 'REJECT', ?, ?)")
                    .params(UUID.randomUUID(), transferId, reviewer.uid(), cleanNote, Timestamp.from(now)).update();
            audit(transferId, reviewer.uid(), "TRANSFER_REJECTED", "PENDING_APPROVAL", "REJECTED", now);
            outbox.appendTransferEvent(transferId, expectedVersion + 1, transfer.reference(), money(transfer.amount()), transfer.currency(), "REJECTED");
        }
        return new ReviewItem(transfer.id(), transfer.reference(), accountReference(transfer.senderId()),
                accountReference(transfer.recipientId()), money(transfer.amount()), transfer.currency(),
                decision.equals("APPROVE") ? "COMPLETED" : "REJECTED", transfer.version() + 1, transfer.createdAt());
    }

    private void createJournal(UUID journalId, UUID transferId, UUID senderId, UUID recipientId,
            BigDecimal amount, Instant now) {
        jdbc.sql("INSERT INTO banking.journals (id, journal_type, reference_key, description, currency, total_amount, posted_at) VALUES (?, 'INTERNAL_TRANSFER', ?, 'Internal demo transfer', 'INR', ?, ?)")
                .params(journalId, "transfer:" + transferId, amount, Timestamp.from(now)).update();
    }

    private void applyLedgerMovement(UUID transferId, UUID journalId, UUID senderId, UUID recipientId,
            BigDecimal amount, Instant now) {
        UUID senderLedger = ledgerAccount(senderId);
        UUID recipientLedger = ledgerAccount(recipientId);
        jdbc.sql("INSERT INTO banking.journal_postings (journal_id, line_number, ledger_account_id, direction, amount, currency) VALUES (?, 1, ?, 'DEBIT', ?, 'INR'), (?, 2, ?, 'CREDIT', ?, 'INR')")
                .params(journalId, senderLedger, amount, journalId, recipientLedger, amount).update();
        int debited = jdbc.sql("UPDATE banking.customer_accounts SET booked_balance = booked_balance - ?, version = version + 1 WHERE id = ? AND status = 'ACTIVE' AND booked_balance >= ?")
                .params(amount, senderId, amount).update();
        if (debited != 1) throw new BankingFailure(409, "There is not enough booked balance to complete this transfer.");
        int credited = jdbc.sql("UPDATE banking.customer_accounts SET booked_balance = booked_balance + ?, version = version + 1 WHERE id = ? AND status = 'ACTIVE'")
                .params(amount, recipientId).update();
        if (credited != 1) throw new BankingFailure(409, "The receiving account cannot accept this transfer.");
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance + ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(amount, Timestamp.from(now), senderLedger).update();
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance - ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(amount, Timestamp.from(now), recipientLedger).update();
    }

    private List<LockedAccount> lockAccounts(UUID senderId, UUID recipientId) {
        List<LockedAccount> accounts = jdbc.sql("SELECT id, status, currency, booked_balance FROM banking.customer_accounts WHERE id IN (?, ?) ORDER BY id FOR UPDATE")
                .params(senderId, recipientId).query((rs, row) -> new LockedAccount(rs.getObject("id", UUID.class),
                        rs.getString("status"), rs.getString("currency"), rs.getBigDecimal("booked_balance"))).list();
        if (accounts.size() != 2) throw new BankingFailure(404, "One of the demo accounts is no longer available.");
        return accounts;
    }

    private LockedAccount getAccount(List<LockedAccount> accounts, UUID id) {
        return accounts.stream().filter(account -> account.id().equals(id)).findFirst()
                .orElseThrow(() -> new BankingFailure(404, "Demo account not found."));
    }

    private UUID ledgerAccount(UUID accountId) {
        return jdbc.sql("SELECT id FROM banking.ledger_accounts WHERE owner_account_id = ? AND account_type = 'LIABILITY'")
                .param(accountId).query(UUID.class).optional()
                .orElseThrow(() -> new IllegalStateException("Customer liability ledger account is missing."));
    }

    private UUID accountId(String uid) {
        return jdbc.sql("SELECT id FROM banking.customer_accounts WHERE owner_uid = ?")
                .param(uid).query(UUID.class).optional().orElseThrow(() -> new BankingFailure(404, "No demo account was found."));
    }

    private TransferReceipt receiptForSender(UUID transferId, String ownerUid) {
        UUID accountId = accountId(ownerUid);
        return jdbc.sql("SELECT t.id, t.receipt_reference, 'SENT' AS direction, recipient.public_reference AS counterparty_reference, t.amount, t.currency, t.status, t.version, t.created_at, t.completed_at FROM banking.transfers t JOIN banking.customer_accounts recipient ON recipient.id = t.recipient_account_id WHERE t.id = ? AND t.sender_account_id = ?")
                .params(transferId, accountId).query(this::receipt).optional()
                .orElseThrow(() -> new BankingFailure(404, "Transfer receipt not found."));
    }

    private TransferReceipt receipt(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        Timestamp completed = rs.getTimestamp("completed_at");
        return new TransferReceipt(rs.getObject("id", UUID.class), rs.getString("receipt_reference"),
                rs.getString("direction"), rs.getString("counterparty_reference"), money(rs.getBigDecimal("amount")),
                rs.getString("currency"), rs.getString("status"), rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(), completed == null ? null : completed.toInstant());
    }

    private String accountReference(UUID id) {
        return jdbc.sql("SELECT public_reference FROM banking.customer_accounts WHERE id = ?")
                .param(id).query(String.class).single();
    }

    private void audit(UUID id, String actor, String action, String from, String to, Instant now) {
        jdbc.sql("INSERT INTO banking.transfer_audit (id, transfer_id, actor_uid, action, from_status, to_status, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(UUID.randomUUID(), id, actor, action, from, to, Timestamp.from(now)).update();
    }

    private static BigDecimal parseAmount(String text) {
        if (text == null || !text.matches("(?:0|[1-9][0-9]{0,7})\\.[0-9]{2}"))
            throw new BankingFailure(400, "Enter an amount with exactly two decimal places.");
        BigDecimal amount = new BigDecimal(text);
        if (amount.compareTo(MIN_TRANSFER) < 0 || amount.compareTo(MAX_TRANSFER) > 0)
            throw new BankingFailure(400, "Transfers must be between INR 1.00 and INR 10,000.00.");
        return amount;
    }

    private static String fingerprint(UUID beneficiaryId, BigDecimal amount) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((beneficiaryId + "|" + amount.toPlainString() + "|INR").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static String validateReviewNote(String note, boolean optional) {
        String clean = note == null ? "" : note.strip();
        if ((!optional && clean.isBlank()) || clean.length() > 300 || clean.codePoints().anyMatch(Character::isISOControl))
            throw new BankingFailure(400, "Provide a review note of up to 300 characters.");
        return clean;
    }

    private static String money(BigDecimal amount) { return amount.setScale(2).toPlainString(); }

    private record LockedAccount(UUID id, String status, String currency, BigDecimal bookedBalance) {}
    private record Idempotency(String fingerprint, UUID transferId) {}
    private record TransferRow(UUID id, String reference, UUID senderId, UUID recipientId, String createdByUid,
            BigDecimal amount, String currency, String status, long version, Instant createdAt) {}
    public record TransferReceipt(UUID id, String receiptReference, String direction, String counterpartyReference,
            String amount, String currency, String status, long version, Instant createdAt, Instant completedAt) {}
    public record ReviewItem(UUID id, String receiptReference, String senderReference, String recipientReference,
            String amount, String currency, String status, long version, Instant createdAt) {}
}
