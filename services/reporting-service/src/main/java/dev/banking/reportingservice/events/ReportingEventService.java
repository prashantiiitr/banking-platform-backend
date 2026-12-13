package dev.banking.reportingservice.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "banking.reporting.enabled", havingValue = "true")
public class ReportingEventService {
    private static final Set<String> SUPPORTED = Set.of("ACCOUNT_OPENED", "TRANSFER_AWAITING_APPROVAL",
            "TRANSFER_COMPLETED", "TRANSFER_REJECTED", "LOAN_APPROVED", "LOAN_REJECTED", "LOAN_REPAYMENT_POSTED",
            "SIMULATED_PAYMENT_REVIEW_REQUIRED", "SIMULATED_PAYMENT_SETTLED", "SIMULATED_PAYMENT_REJECTED");
    private static final Set<String> BOOKED = Set.of("ACCOUNT_OPENED", "TRANSFER_COMPLETED", "LOAN_APPROVED",
            "LOAN_REPAYMENT_POSTED", "SIMULATED_PAYMENT_SETTLED");
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public ReportingEventService(JdbcClient jdbc, ObjectMapper mapper) { this.jdbc = jdbc; this.mapper = mapper; }

    @Transactional
    public void receive(byte[] bytes) {
        BankingEvent event = decode(bytes);
        String amountText = text(event.payload(), "openingCredit", "amount");
        String currency = text(event.payload(), "currency");
        BigDecimal amount;
        try { amount = new BigDecimal(amountText).setScale(2); }
        catch (RuntimeException invalid) { throw new InvalidBankingEvent(); }
        if (amount.signum() < 0 || !"INR".equals(currency)) throw new InvalidBankingEvent();

        Instant receivedAt = Instant.now();
        int inserted;
        try {
            inserted = jdbc.sql("INSERT INTO reporting.event_archive (event_id, event_type, aggregate_id, aggregate_version, occurred_at, event_json, received_at) VALUES (?, ?, ?, ?, ?, CAST(? AS JSONB), ?) ON CONFLICT (event_id) DO NOTHING")
                    .params(event.eventId(), event.eventType(), event.aggregateId(), event.aggregateVersion(),
                            Timestamp.from(event.occurredAt()), mapper.writeValueAsString(event), Timestamp.from(receivedAt)).update();
        } catch (JsonProcessingException invalid) { throw new InvalidBankingEvent(); }
        if (inserted == 0 || !BOOKED.contains(event.eventType())) return;

        var utcDate = event.occurredAt().atZone(ZoneOffset.UTC).toLocalDate();
        jdbc.sql("INSERT INTO reporting.daily_event_totals (event_date, event_type, currency, event_count, amount_total, updated_at) VALUES (?, ?, ?, 1, ?, ?) ON CONFLICT (event_date, event_type, currency) DO UPDATE SET event_count = reporting.daily_event_totals.event_count + 1, amount_total = reporting.daily_event_totals.amount_total + EXCLUDED.amount_total, updated_at = EXCLUDED.updated_at")
                .params(utcDate, event.eventType(), currency, amount, Timestamp.from(receivedAt)).update();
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
