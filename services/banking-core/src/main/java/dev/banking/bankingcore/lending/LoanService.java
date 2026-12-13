package dev.banking.bankingcore.lending;

import dev.banking.bankingcore.accounts.BankingFailure;
import dev.banking.bankingcore.events.OutboxEventWriter;
import dev.banking.security.IdentityProvider.Identity;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class LoanService {
    private static final int DEMO_APR_BPS = 600;
    private static final BigDecimal MONTHLY_RATE = BigDecimal.valueOf(DEMO_APR_BPS)
            .divide(BigDecimal.valueOf(120_000), MathContext.DECIMAL128);
    private static final UUID INTEREST_LEDGER_ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final JdbcClient jdbc;
    private final OutboxEventWriter outbox;

    public LoanService(JdbcClient jdbc, OutboxEventWriter outbox) { this.jdbc = jdbc; this.outbox = outbox; }

    @Transactional
    public LoanSummary apply(Identity identity, BigDecimal requestedPrincipal, int termMonths, UUID idempotencyKey) {
        if (!identity.emailVerified() || identity.email() == null || identity.email().isBlank())
            throw new BankingFailure(403, "A verified email is required to apply.");
        BigDecimal principal = normalizePrincipal(requestedPrincipal);
        if (termMonths != 3 && termMonths != 6) throw new BankingFailure(400, "Choose a three- or six-month demo term.");

        UUID accountId = jdbc.sql("SELECT id FROM banking.customer_accounts WHERE owner_uid = ?")
                .param(identity.uid()).query(UUID.class).optional()
                .orElseThrow(() -> new BankingFailure(404, "Open a demo account before applying."));
        var account = jdbc.sql("SELECT id, status FROM banking.customer_accounts WHERE id = ? FOR UPDATE")
                .param(accountId).query((rs, row) -> new AccountLock(rs.getObject("id", UUID.class), rs.getString("status"))).single();
        if (!account.status().equals("ACTIVE")) throw new BankingFailure(403, "An active account is required to apply.");

        String fingerprint = fingerprint(principal.toPlainString() + "|" + termMonths + "|INR|APR=" + DEMO_APR_BPS);
        Instant now = Instant.now();
        jdbc.sql("INSERT INTO banking.loan_application_idempotency (owner_uid, idempotency_key, request_fingerprint, loan_id, created_at) VALUES (?, ?, ?, NULL, ?) ON CONFLICT (owner_uid, idempotency_key) DO NOTHING")
                .params(identity.uid(), idempotencyKey, fingerprint, Timestamp.from(now)).update();
        var prior = jdbc.sql("SELECT request_fingerprint, loan_id FROM banking.loan_application_idempotency WHERE owner_uid = ? AND idempotency_key = ? FOR UPDATE")
                .params(identity.uid(), idempotencyKey)
                .query((rs, row) -> new AppliedKey(rs.getString("request_fingerprint"), rs.getObject("loan_id", UUID.class))).single();
        if (!prior.fingerprint().equals(fingerprint)) throw new BankingFailure(409, "This idempotency key was used for a different loan request.");
        if (prior.loanId() != null) return myLoan(identity.uid(), prior.loanId());

        boolean active = jdbc.sql("SELECT COUNT(*) FROM banking.loans WHERE customer_account_id = ? AND status IN ('PENDING_APPROVAL', 'ACTIVE')")
                .param(accountId).query(Long.class).single() > 0;
        if (active) throw new BankingFailure(409, "An active or pending demo loan already exists for this account.");

        UUID loanId = UUID.randomUUID();
        BigDecimal payment = monthlyPayment(principal, termMonths);
        jdbc.sql("INSERT INTO banking.loans (id, owner_uid, customer_account_id, principal, annual_interest_bps, term_months, scheduled_payment, status, version, applied_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING_APPROVAL', 0, ?)")
                .params(loanId, identity.uid(), accountId, principal, DEMO_APR_BPS, termMonths, payment, Timestamp.from(now)).update();
        jdbc.sql("UPDATE banking.loan_application_idempotency SET loan_id = ? WHERE owner_uid = ? AND idempotency_key = ?")
                .params(loanId, identity.uid(), idempotencyKey).update();
        audit(loanId, identity.uid(), "LOAN_APPLIED", null, "PENDING_APPROVAL", now);
        return myLoan(identity.uid(), loanId);
    }

    @Transactional(readOnly = true)
    public List<LoanSummary> myLoans(Identity identity) {
        var ids = jdbc.sql("SELECT id FROM banking.loans WHERE owner_uid = ? ORDER BY applied_at DESC LIMIT 25")
                .param(identity.uid()).query(UUID.class).list();
        return ids.stream().map(id -> myLoan(identity.uid(), id)).toList();
    }

    @Transactional(readOnly = true)
    public List<ReviewItem> reviewQueue() {
        return jdbc.sql("SELECT l.id, a.public_reference, l.principal, l.annual_interest_bps, l.term_months, l.scheduled_payment, l.version, l.applied_at FROM banking.loans l JOIN banking.customer_accounts a ON a.id = l.customer_account_id WHERE l.status = 'PENDING_APPROVAL' ORDER BY l.applied_at, l.id")
                .query((rs, row) -> new ReviewItem(rs.getObject("id", UUID.class), rs.getString("public_reference"),
                        money(rs.getBigDecimal("principal")), rs.getInt("annual_interest_bps"), rs.getInt("term_months"),
                        money(rs.getBigDecimal("scheduled_payment")), rs.getLong("version"),
                        rs.getTimestamp("applied_at").toInstant())).list();
    }

    @Transactional
    public LoanSummary decide(Identity reviewer, UUID loanId, String decision, String note, long expectedVersion) {
        String cleanNote = normalizeNote(note, "REJECT".equals(decision));
        var loan = jdbc.sql("SELECT id, owner_uid, customer_account_id, principal, annual_interest_bps, term_months, scheduled_payment, status, version FROM banking.loans WHERE id = ? FOR UPDATE")
                .param(loanId).query((rs, row) -> new LoanRow(rs.getObject("id", UUID.class), rs.getString("owner_uid"),
                        rs.getObject("customer_account_id", UUID.class), rs.getBigDecimal("principal"),
                        rs.getInt("annual_interest_bps"), rs.getInt("term_months"), rs.getBigDecimal("scheduled_payment"),
                        rs.getString("status"), rs.getLong("version"))).optional()
                .orElseThrow(() -> new BankingFailure(404, "Loan application not found."));
        if (!loan.status().equals("PENDING_APPROVAL") || loan.version() != expectedVersion)
            throw new BankingFailure(409, "This loan application changed or is no longer awaiting review.");
        if (loan.ownerUid().equals(reviewer.uid())) throw new BankingFailure(403, "You cannot review your own loan application.");
        if (!decision.equals("APPROVE") && !decision.equals("REJECT")) throw new BankingFailure(400, "Choose approve or reject.");

        Instant now = Instant.now();
        if (decision.equals("REJECT")) {
            jdbc.sql("UPDATE banking.loans SET status = 'REJECTED', version = version + 1, reviewer_uid = ?, reviewer_note = ?, reviewed_at = ? WHERE id = ? AND status = 'PENDING_APPROVAL' AND version = ?")
                    .params(reviewer.uid(), cleanNote, Timestamp.from(now), loanId, expectedVersion).update();
            audit(loanId, reviewer.uid(), "LOAN_REJECTED", "PENDING_APPROVAL", "REJECTED", now);
            outbox.appendLoanEvent(loanId, expectedVersion + 1, loanReference(loanId), money(loan.principal()), "INR", "LOAN_REJECTED");
            return myLoan(loan.ownerUid(), loanId);
        }

        var account = jdbc.sql("SELECT id, status, booked_balance FROM banking.customer_accounts WHERE id = ? FOR UPDATE")
                .param(loan.accountId()).query((rs, row) -> new AccountState(rs.getObject("id", UUID.class),
                        rs.getString("status"), rs.getBigDecimal("booked_balance"))).single();
        if (!account.status().equals("ACTIVE")) throw new BankingFailure(409, "This account cannot receive the simulated loan.");
        var customerLiability = customerLiability(account.id());
        UUID loanLedger = UUID.randomUUID();
        jdbc.sql("INSERT INTO banking.ledger_accounts (id, account_code, owner_account_id, account_type, normal_side, currency, created_at) VALUES (?, ?, NULL, 'ASSET', 'DEBIT', 'INR', ?)")
                .params(loanLedger, "LOAN_RECEIVABLE_" + loanId, Timestamp.from(now)).update();
        jdbc.sql("INSERT INTO banking.ledger_balances (ledger_account_id, debit_positive_balance, updated_at) VALUES (?, 0.00, ?)")
                .params(loanLedger, Timestamp.from(now)).update();
        UUID journal = UUID.randomUUID();
        jdbc.sql("INSERT INTO banking.journals (id, journal_type, reference_key, description, currency, total_amount, posted_at) VALUES (?, 'LOAN_DISBURSEMENT', ?, 'Synthetic demo loan disbursement', 'INR', ?, ?)")
                .params(journal, "loan-disbursement:" + loanId, loan.principal(), Timestamp.from(now)).update();
        postPair(journal, loanLedger, "DEBIT", customerLiability, "CREDIT", loan.principal());
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance + ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(loan.principal(), Timestamp.from(now), loanLedger).update();
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance - ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(loan.principal(), Timestamp.from(now), customerLiability).update();
        jdbc.sql("UPDATE banking.customer_accounts SET booked_balance = booked_balance + ?, version = version + 1 WHERE id = ?")
                .params(loan.principal(), account.id()).update();
        jdbc.sql("UPDATE banking.loans SET status = 'ACTIVE', version = version + 1, receivable_ledger_account_id = ?, reviewer_uid = ?, reviewer_note = ?, reviewed_at = ?, opened_at = ? WHERE id = ? AND status = 'PENDING_APPROVAL' AND version = ?")
                .params(loanLedger, reviewer.uid(), cleanNote, Timestamp.from(now), Timestamp.from(now), loanId, expectedVersion).update();
        createSchedule(loanId, loan.principal(), loan.termMonths(), loan.scheduledPayment(), LocalDate.now(ZoneOffset.UTC));
        audit(loanId, reviewer.uid(), "LOAN_APPROVED", "PENDING_APPROVAL", "ACTIVE", now);
        outbox.appendLoanEvent(loanId, expectedVersion + 1, loanReference(loanId), money(loan.principal()), "INR", "LOAN_APPROVED");
        return myLoan(loan.ownerUid(), loanId);
    }

    @Transactional
    public RepaymentReceipt repay(Identity identity, UUID loanId, int installmentNumber, UUID idempotencyKey) {
        var loan = jdbc.sql("SELECT id, customer_account_id, receivable_ledger_account_id, status, version FROM banking.loans WHERE id = ? AND owner_uid = ? FOR UPDATE")
                .params(loanId, identity.uid()).query((rs, row) -> new RepaymentLoan(rs.getObject("id", UUID.class),
                        rs.getObject("customer_account_id", UUID.class), rs.getObject("receivable_ledger_account_id", UUID.class),
                        rs.getString("status"), rs.getLong("version"))).optional()
                .orElseThrow(() -> new BankingFailure(404, "Loan not found."));
        var prior = jdbc.sql("SELECT id, receipt_reference, principal_component, interest_component, amount, installment_number, posted_at FROM banking.loan_repayments WHERE loan_id = ? AND idempotency_key = ?")
                .params(loanId, idempotencyKey).query((rs, row) -> new RepaymentReceipt(rs.getObject("id", UUID.class),
                        rs.getString("receipt_reference"), loanId, rs.getInt("installment_number"),
                        money(rs.getBigDecimal("principal_component")), money(rs.getBigDecimal("interest_component")),
                        money(rs.getBigDecimal("amount")), rs.getTimestamp("posted_at").toInstant())).optional();
        if (prior.isPresent()) {
            if (prior.get().installmentNumber() != installmentNumber) throw new BankingFailure(409, "This idempotency key belongs to another installment.");
            return prior.get();
        }
        if (!loan.status().equals("ACTIVE")) throw new BankingFailure(409, "This loan has no installment available for repayment.");

        var account = jdbc.sql("SELECT id, status, currency, booked_balance FROM banking.customer_accounts WHERE id = ? FOR UPDATE")
                .param(loan.accountId()).query((rs, row) -> new AccountState(rs.getObject("id", UUID.class),
                        rs.getString("status"), rs.getBigDecimal("booked_balance"))).single();
        if (!account.status().equals("ACTIVE")) throw new BankingFailure(409, "An active account is required for repayment.");
        var installment = jdbc.sql("SELECT due_date, principal_due, interest_due, principal_paid, interest_paid, status FROM banking.loan_installments WHERE loan_id = ? AND installment_number = ? FOR UPDATE")
                .params(loanId, installmentNumber).query((rs, row) -> new InstallmentRow(rs.getObject("due_date", LocalDate.class),
                        rs.getBigDecimal("principal_due"), rs.getBigDecimal("interest_due"),
                        rs.getBigDecimal("principal_paid"), rs.getBigDecimal("interest_paid"), rs.getString("status"))).optional()
                .orElseThrow(() -> new BankingFailure(404, "Installment not found."));
        if (!installment.status().equals("DUE")) throw new BankingFailure(409, "This installment has already been paid.");
        BigDecimal principalPart = installment.principalDue().subtract(installment.principalPaid());
        BigDecimal interestPart = installment.interestDue().subtract(installment.interestPaid());
        BigDecimal total = principalPart.add(interestPart).setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal held = jdbc.sql("SELECT COALESCE((SELECT SUM(amount) FROM banking.transfer_holds WHERE account_id = ? AND status = 'ACTIVE'), 0.00) + COALESCE((SELECT SUM(amount) FROM banking.simulated_payment_holds WHERE account_id = ? AND status = 'ACTIVE'), 0.00)")
                .params(account.id(), account.id()).query(BigDecimal.class).single();
        BigDecimal available = account.bookedBalance().subtract(held);
        if (available.compareTo(total) < 0) throw new BankingFailure(409, "Available demo balance is too low to pay this installment.");

        Instant now = Instant.now();
        UUID repaymentId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        String receipt = "LOAN-" + repaymentId.toString().replace("-", "").substring(0, 18).toUpperCase(java.util.Locale.ROOT);
        var liabilityLedger = customerLiability(account.id());
        jdbc.sql("INSERT INTO banking.journals (id, journal_type, reference_key, description, currency, total_amount, posted_at) VALUES (?, 'LOAN_REPAYMENT', ?, 'Synthetic loan installment repayment', 'INR', ?, ?)")
                .params(journalId, "loan-repayment:" + repaymentId, total, Timestamp.from(now)).update();
        postRepayment(journalId, liabilityLedger, loan.receivableLedgerId(), principalPart, interestPart, total);
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance + ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(total, Timestamp.from(now), liabilityLedger).update();
        jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance - ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(principalPart, Timestamp.from(now), loan.receivableLedgerId()).update();
        if (interestPart.signum() > 0) jdbc.sql("UPDATE banking.ledger_balances SET debit_positive_balance = debit_positive_balance - ?, updated_at = ? WHERE ledger_account_id = ?")
                .params(interestPart, Timestamp.from(now), INTEREST_LEDGER_ACCOUNT).update();
        jdbc.sql("UPDATE banking.customer_accounts SET booked_balance = booked_balance - ?, version = version + 1 WHERE id = ? AND booked_balance >= ?")
                .params(total, account.id(), total).update();
        jdbc.sql("UPDATE banking.loan_installments SET principal_paid = principal_due, interest_paid = interest_due, status = 'PAID' WHERE loan_id = ? AND installment_number = ? AND status = 'DUE'")
                .params(loanId, installmentNumber).update();
        jdbc.sql("INSERT INTO banking.loan_repayments (id, receipt_reference, loan_id, customer_account_id, installment_number, journal_id, principal_component, interest_component, amount, idempotency_key, posted_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(repaymentId, receipt, loanId, account.id(), installmentNumber, journalId, principalPart, interestPart,
                        total, idempotencyKey, Timestamp.from(now)).update();
        boolean paid = jdbc.sql("SELECT COUNT(*) FROM banking.loan_installments WHERE loan_id = ? AND status <> 'PAID'")
                .param(loanId).query(Long.class).single() == 0;
        String nextStatus = paid ? "PAID" : "ACTIVE";
        jdbc.sql("UPDATE banking.loans SET status = ?, version = version + 1 WHERE id = ? AND status = 'ACTIVE'")
                .params(nextStatus, loanId).update();
        audit(loanId, identity.uid(), paid ? "LOAN_PAID" : "LOAN_REPAID", "ACTIVE", nextStatus, now);
        outbox.appendLoanEvent(loanId, loan.version() + 1, loanReference(loanId), money(total), "INR", "LOAN_REPAYMENT_POSTED");
        return new RepaymentReceipt(repaymentId, receipt, loanId, installmentNumber, money(principalPart),
                money(interestPart), money(total), now);
    }

    private LoanSummary myLoan(String ownerUid, UUID id) {
        var loan = jdbc.sql("SELECT id, customer_account_id, principal, annual_interest_bps, term_months, scheduled_payment, status, version, reviewer_note, applied_at, reviewed_at FROM banking.loans WHERE id = ? AND owner_uid = ?")
                .params(id, ownerUid).query((rs, row) -> new LoanRow(rs.getObject("id", UUID.class), ownerUid,
                        rs.getObject("customer_account_id", UUID.class), rs.getBigDecimal("principal"),
                        rs.getInt("annual_interest_bps"), rs.getInt("term_months"), rs.getBigDecimal("scheduled_payment"),
                        rs.getString("status"), rs.getLong("version"), rs.getString("reviewer_note"),
                        rs.getTimestamp("applied_at").toInstant(), rs.getTimestamp("reviewed_at") == null ? null : rs.getTimestamp("reviewed_at").toInstant())).single();
        var installments = jdbc.sql("SELECT installment_number, due_date, principal_due, interest_due, principal_paid, interest_paid, status FROM banking.loan_installments WHERE loan_id = ? ORDER BY installment_number")
                .param(id).query((rs, row) -> new Installment(rs.getInt("installment_number"), rs.getObject("due_date", LocalDate.class),
                        money(rs.getBigDecimal("principal_due")), money(rs.getBigDecimal("interest_due")),
                        money(rs.getBigDecimal("principal_paid")), money(rs.getBigDecimal("interest_paid")), rs.getString("status"))).list();
        var receipts = jdbc.sql("SELECT id, receipt_reference, installment_number, principal_component, interest_component, amount, posted_at FROM banking.loan_repayments WHERE loan_id = ? ORDER BY posted_at DESC")
                .param(id).query((rs, row) -> new RepaymentReceipt(rs.getObject("id", UUID.class), rs.getString("receipt_reference"), id,
                        rs.getInt("installment_number"), money(rs.getBigDecimal("principal_component")),
                        money(rs.getBigDecimal("interest_component")), money(rs.getBigDecimal("amount")),
                        rs.getTimestamp("posted_at").toInstant())).list();
        BigDecimal principalRemaining = installments.stream().map(i -> new BigDecimal(i.principalDue()).subtract(new BigDecimal(i.principalPaid())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal due = installments.stream().map(i -> new BigDecimal(i.principalDue()).subtract(new BigDecimal(i.principalPaid()))
                        .add(new BigDecimal(i.interestDue()).subtract(new BigDecimal(i.interestPaid()))))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new LoanSummary(loan.id(), loan.status(), money(loan.principal()), loan.annualInterestBps(), loan.termMonths(),
                money(loan.scheduledPayment()), money(principalRemaining), money(due), loan.version(), loan.reviewerNote(),
                loan.appliedAt(), loan.reviewedAt(), installments, receipts);
    }

    private void createSchedule(UUID loanId, BigDecimal principal, int months, BigDecimal payment, LocalDate openedDate) {
        BigDecimal remaining = principal;
        for (int month = 1; month <= months; month++) {
            BigDecimal interest = remaining.multiply(MONTHLY_RATE).setScale(2, RoundingMode.HALF_UP);
            BigDecimal principalDue = month == months ? remaining : payment.subtract(interest).setScale(2, RoundingMode.HALF_UP);
            if (principalDue.signum() <= 0 || principalDue.compareTo(remaining) > 0)
                throw new BankingFailure(500, "Unable to create a valid demo loan schedule.");
            jdbc.sql("INSERT INTO banking.loan_installments (loan_id, installment_number, due_date, principal_due, interest_due, principal_paid, interest_paid, status) VALUES (?, ?, ?, ?, ?, 0.00, 0.00, 'DUE')")
                    .params(loanId, month, openedDate.plusMonths(month), principalDue, interest).update();
            remaining = remaining.subtract(principalDue);
        }
    }

    private UUID customerLiability(UUID accountId) {
        return jdbc.sql("SELECT id FROM banking.ledger_accounts WHERE owner_account_id = ? AND account_type = 'LIABILITY'")
                .param(accountId).query(UUID.class).optional()
                .orElseThrow(() -> new BankingFailure(503, "Account ledger is unavailable."));
    }

    private void postPair(UUID journalId, UUID debitLedger, String debitDirection, UUID creditLedger,
            String creditDirection, BigDecimal amount) {
        jdbc.sql("INSERT INTO banking.journal_postings (journal_id, line_number, ledger_account_id, direction, amount, currency) VALUES (?, 1, ?, ?, ?, 'INR'), (?, 2, ?, ?, ?, 'INR')")
                .params(journalId, debitLedger, debitDirection, amount, journalId, creditLedger, creditDirection, amount).update();
    }

    private void postRepayment(UUID journal, UUID liability, UUID receivable, BigDecimal principal,
            BigDecimal interest, BigDecimal total) {
        if (interest.signum() == 0) {
            postPair(journal, liability, "DEBIT", receivable, "CREDIT", principal);
            return;
        }
        jdbc.sql("INSERT INTO banking.journal_postings (journal_id, line_number, ledger_account_id, direction, amount, currency) VALUES (?, 1, ?, 'DEBIT', ?, 'INR'), (?, 2, ?, 'CREDIT', ?, 'INR'), (?, 3, ?, 'CREDIT', ?, 'INR')")
                .params(journal, liability, total, journal, receivable, principal, journal, INTEREST_LEDGER_ACCOUNT, interest).update();
    }

    private void audit(UUID loanId, String actor, String action, String fromStatus, String toStatus, Instant now) {
        jdbc.sql("INSERT INTO banking.loan_audit (id, loan_id, actor_uid, action, from_status, to_status, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(UUID.randomUUID(), loanId, actor, action, fromStatus, toStatus, Timestamp.from(now)).update();
    }

    private BigDecimal normalizePrincipal(BigDecimal amount) {
        if (amount == null || amount.scale() > 2) throw new BankingFailure(400, "Enter an amount with up to two decimal places.");
        BigDecimal normalized = amount.setScale(2, RoundingMode.UNNECESSARY);
        if (normalized.compareTo(new BigDecimal("100.00")) < 0 || normalized.compareTo(new BigDecimal("5000.00")) > 0)
            throw new BankingFailure(400, "Demo loan amounts must be between INR 100.00 and INR 5,000.00.");
        return normalized;
    }

    private BigDecimal monthlyPayment(BigDecimal principal, int months) {
        BigDecimal factor = BigDecimal.ONE.add(MONTHLY_RATE).pow(months, MathContext.DECIMAL128);
        return principal.multiply(MONTHLY_RATE).multiply(factor)
                .divide(factor.subtract(BigDecimal.ONE), 2, RoundingMode.HALF_UP);
    }

    private String normalizeNote(String note, boolean required) {
        String value = note == null ? "" : note.strip();
        if ((required && value.isBlank()) || value.length() > 300 || value.codePoints().anyMatch(Character::isISOControl))
            throw new BankingFailure(400, "Provide a review note of up to 300 characters.");
        return value.isBlank() ? null : value;
    }

    private String fingerprint(String input) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private String loanReference(UUID id) {
        return "LOAN-" + id.toString().replace("-", "").substring(0, 18).toUpperCase(java.util.Locale.ROOT);
    }

    private static String money(BigDecimal amount) { return amount.setScale(2, RoundingMode.HALF_UP).toPlainString(); }

    private record AccountLock(UUID id, String status) {}
    private record AccountState(UUID id, String status, BigDecimal bookedBalance) {}
    private record AppliedKey(String fingerprint, UUID loanId) {}
    private record LoanRow(UUID id, String ownerUid, UUID accountId, BigDecimal principal, int annualInterestBps,
            int termMonths, BigDecimal scheduledPayment, String status, long version, String reviewerNote,
            Instant appliedAt, Instant reviewedAt) {
        LoanRow(UUID id, String ownerUid, UUID accountId, BigDecimal principal, int annualInterestBps,
                int termMonths, BigDecimal scheduledPayment, String status, long version) {
            this(id, ownerUid, accountId, principal, annualInterestBps, termMonths, scheduledPayment,
                    status, version, null, null, null);
        }
    }
    private record RepaymentLoan(UUID id, UUID accountId, UUID receivableLedgerId, String status, long version) {}
    private record InstallmentRow(LocalDate dueDate, BigDecimal principalDue, BigDecimal interestDue,
            BigDecimal principalPaid, BigDecimal interestPaid, String status) {}
    public record Installment(int number, LocalDate dueDate, String principalDue, String interestDue,
            String principalPaid, String interestPaid, String status) {}
    public record RepaymentReceipt(UUID id, String receiptReference, UUID loanId, int installmentNumber,
            String principalComponent, String interestComponent, String amount, Instant postedAt) {}
    public record LoanSummary(UUID id, String status, String principal, int annualInterestBps, int termMonths,
            String scheduledPayment, String outstandingPrincipal, String totalRemaining, long version,
            String reviewerNote, Instant appliedAt, Instant reviewedAt, List<Installment> installments,
            List<RepaymentReceipt> receipts) {}
    public record ReviewItem(UUID id, String accountReference, String principal, int annualInterestBps,
            int termMonths, String scheduledPayment, long version, Instant appliedAt) {}
}
