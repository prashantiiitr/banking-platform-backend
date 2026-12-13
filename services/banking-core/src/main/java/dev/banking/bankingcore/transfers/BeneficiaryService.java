package dev.banking.bankingcore.transfers;

import dev.banking.bankingcore.accounts.BankingFailure;
import dev.banking.security.IdentityProvider.Identity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class BeneficiaryService {
    private final JdbcClient jdbc;
    public BeneficiaryService(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public List<Beneficiary> list(Identity identity) {
        return jdbc.sql("SELECT b.id, b.nickname, a.public_reference, a.currency, b.status, b.created_at FROM banking.beneficiaries b JOIN banking.customer_accounts a ON a.id = b.recipient_account_id WHERE b.owner_uid = ? ORDER BY b.created_at DESC")
                .param(identity.uid()).query((rs, row) -> new Beneficiary(rs.getObject("id", UUID.class),
                        rs.getString("nickname"), rs.getString("public_reference"), rs.getString("currency"),
                        rs.getString("status"), rs.getTimestamp("created_at").toInstant())).list();
    }

    @Transactional
    public Beneficiary add(Identity identity, String accountReference, String nickname) {
        String cleanReference = accountReference == null ? "" : accountReference.strip().toUpperCase(java.util.Locale.ROOT);
        String cleanNickname = nickname == null ? "" : nickname.strip();
        if (!cleanReference.matches("DEMO-(?:[A-F0-9]{12}|[A-F0-9]{18})") || cleanNickname.length() < 2 || cleanNickname.length() > 60
                || cleanNickname.codePoints().anyMatch(Character::isISOControl)) {
            throw new BankingFailure(400, "Enter a valid demo account reference and nickname.");
        }
        UUID ownerAccount = jdbc.sql("SELECT id FROM banking.customer_accounts WHERE owner_uid = ? AND status = 'ACTIVE'")
                .param(identity.uid()).query(UUID.class).optional()
                .orElseThrow(() -> new BankingFailure(403, "Open an active demo account before adding a beneficiary."));
        var destination = jdbc.sql("SELECT id, currency, status FROM banking.customer_accounts WHERE public_reference = ?")
                .param(cleanReference).query((rs, row) -> new Destination(rs.getObject("id", UUID.class),
                        rs.getString("currency"), rs.getString("status"))).optional()
                .orElseThrow(() -> new BankingFailure(404, "That demo account could not be found."));
        if (ownerAccount.equals(destination.id())) throw new BankingFailure(400, "Choose another customer's demo account.");
        if (!destination.status().equals("ACTIVE") || !destination.currency().equals("INR"))
            throw new BankingFailure(409, "That account cannot receive demo transfers.");

        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.sql("INSERT INTO banking.beneficiaries (id, owner_uid, recipient_account_id, nickname, status, created_at) VALUES (?, ?, ?, ?, 'ACTIVE', ?)")
                .params(id, identity.uid(), destination.id(), cleanNickname, Timestamp.from(now)).update();
        return find(id, identity.uid());
    }

    @Transactional(readOnly = true)
    public Beneficiary find(UUID id, String ownerUid) {
        return jdbc.sql("SELECT b.id, b.nickname, a.public_reference, a.currency, b.status, b.created_at FROM banking.beneficiaries b JOIN banking.customer_accounts a ON a.id = b.recipient_account_id WHERE b.id = ? AND b.owner_uid = ?")
                .params(id, ownerUid).query((rs, row) -> new Beneficiary(rs.getObject("id", UUID.class),
                        rs.getString("nickname"), rs.getString("public_reference"), rs.getString("currency"),
                        rs.getString("status"), rs.getTimestamp("created_at").toInstant())).optional()
                .orElseThrow(() -> new BankingFailure(404, "Beneficiary not found."));
    }

    private record Destination(UUID id, String currency, String status) {}
    public record Beneficiary(UUID id, String nickname, String accountReference, String currency, String status, Instant createdAt) {}
}
