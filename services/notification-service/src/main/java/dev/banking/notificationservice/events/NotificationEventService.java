package dev.banking.notificationservice.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.notifications.enabled", havingValue = "true")
public class NotificationEventService {
    private static final Set<String> SUPPORTED = Set.of("ACCOUNT_OPENED", "TRANSFER_AWAITING_APPROVAL",
            "TRANSFER_COMPLETED", "TRANSFER_REJECTED", "LOAN_APPROVED", "LOAN_REJECTED", "LOAN_REPAYMENT_POSTED",
            "SIMULATED_PAYMENT_REVIEW_REQUIRED", "SIMULATED_PAYMENT_SETTLED", "SIMULATED_PAYMENT_REJECTED");
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public NotificationEventService(JdbcClient jdbc, ObjectMapper mapper) { this.jdbc = jdbc; this.mapper = mapper; }

    @Transactional
    public void receive(byte[] bytes) {
        BankingEvent event = decode(bytes);
        String reference = text(event.payload(), "accountReference", "receiptReference", "loanReference");
        String amountText = text(event.payload(), "openingCredit", "amount");
        String currency = text(event.payload(), "currency");
        String status = event.payload().path("status").asText("RECORDED");
        BigDecimal amount;
        try { amount = new BigDecimal(amountText).setScale(2); }
        catch (RuntimeException invalid) { throw new InvalidBankingEvent(); }
        if (amount.signum() < 0 || !"INR".equals(currency)) throw new InvalidBankingEvent();
        Instant receivedAt = Instant.now();
        int inserted = jdbc.sql("INSERT INTO notifications.event_inbox (event_id, event_type, aggregate_id, received_at) VALUES (?, ?, ?, ?) ON CONFLICT (event_id) DO NOTHING")
                .params(event.eventId(), event.eventType(), event.aggregateId(), Timestamp.from(receivedAt)).update();
        if (inserted == 0) return;
        jdbc.sql("INSERT INTO notifications.notification_records (event_id, category, reference, amount, currency, status, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(event.eventId(), event.eventType(), reference, amount, currency, status, Timestamp.from(event.occurredAt())).update();
    }

    private BankingEvent decode(byte[] bytes) {
        try {
            BankingEvent event = mapper.readValue(bytes, BankingEvent.class);
            if (event.eventId() == null || !SUPPORTED.contains(event.eventType()) || event.schemaVersion() != 1
                    || event.aggregateId() == null || event.aggregateId().isBlank() || event.aggregateVersion() < 0
                    || event.occurredAt() == null || event.correlationId() == null || event.payload() == null)
                throw new InvalidBankingEvent();
            return event;
        } catch (java.io.IOException malformed) { throw new InvalidBankingEvent(); }
    }

    private String text(com.fasterxml.jackson.databind.JsonNode payload, String... candidates) {
        for (String key : candidates) {
            var value = payload.get(key);
            if (value != null && value.isTextual() && !value.asText().isBlank()) return value.asText();
        }
        throw new InvalidBankingEvent();
    }
}
