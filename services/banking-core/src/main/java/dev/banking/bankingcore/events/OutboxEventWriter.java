package dev.banking.bankingcore.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class OutboxEventWriter {
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final String accountsTopic;
    private final String paymentsTopic;

    public OutboxEventWriter(JdbcClient jdbc, ObjectMapper mapper,
            @Value("${banking.events.outbox.topics.accounts}") String accountsTopic,
            @Value("${banking.events.outbox.topics.payments}") String paymentsTopic) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.accountsTopic = accountsTopic;
        this.paymentsTopic = paymentsTopic;
    }

    public UUID appendAccountOpened(UUID accountId, long version, String reference,
            String openingCredit, String currency) {
        ObjectNode payload = mapper.createObjectNode();
        payload.put("accountReference", reference);
        payload.put("openingCredit", openingCredit);
        payload.put("currency", currency);
        return append("ACCOUNT_OPENED", accountId.toString(), version, accountsTopic, payload);
    }

    public UUID appendTransferEvent(UUID transferId, long version, String receiptReference,
            String amount, String currency, String status) {
        String type = switch (status) {
            case "PENDING_APPROVAL" -> "TRANSFER_AWAITING_APPROVAL";
            case "COMPLETED" -> "TRANSFER_COMPLETED";
            case "REJECTED" -> "TRANSFER_REJECTED";
            default -> throw new IllegalArgumentException("Unsupported transfer event status");
        };
        ObjectNode payload = mapper.createObjectNode();
        payload.put("transferId", transferId.toString());
        payload.put("receiptReference", receiptReference);
        payload.put("amount", amount);
        payload.put("currency", currency);
        payload.put("status", status);
        return append(type, transferId.toString(), version, paymentsTopic, payload);
    }

    public UUID appendLoanEvent(UUID loanId, long version, String loanReference,
            String amount, String currency, String eventType) {
        String topic = switch (eventType) {
            case "LOAN_APPROVED", "LOAN_REJECTED" -> accountsTopic;
            case "LOAN_REPAYMENT_POSTED" -> paymentsTopic;
            default -> throw new IllegalArgumentException("Unsupported loan event type");
        };
        ObjectNode payload = mapper.createObjectNode();
        payload.put("loanReference", loanReference);
        payload.put("amount", amount);
        payload.put("currency", currency);
        payload.put("eventType", eventType);
        return append(eventType, loanId.toString(), version, topic, payload);
    }

    public UUID appendPaymentEvent(UUID paymentId, long version, String receiptReference,
            String amount, String currency, String status) {
        String type = switch (status) {
            case "PENDING_REVIEW" -> "SIMULATED_PAYMENT_REVIEW_REQUIRED";
            case "SETTLED" -> "SIMULATED_PAYMENT_SETTLED";
            case "REJECTED" -> "SIMULATED_PAYMENT_REJECTED";
            default -> throw new IllegalArgumentException("Unsupported simulated payment status");
        };
        ObjectNode payload = mapper.createObjectNode();
        payload.put("paymentId", paymentId.toString());
        payload.put("receiptReference", receiptReference);
        payload.put("amount", amount);
        payload.put("currency", currency);
        payload.put("status", status);
        return append(type, paymentId.toString(), version, paymentsTopic, payload);
    }

    private UUID append(String eventType, String aggregateId, long aggregateVersion,
            String topic, ObjectNode payload) {
        Instant now = Instant.now();
        UUID eventId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        ObjectNode event = mapper.createObjectNode();
        event.put("eventId", eventId.toString());
        event.put("eventType", eventType);
        event.put("schemaVersion", 1);
        event.put("aggregateId", aggregateId);
        event.put("aggregateVersion", aggregateVersion);
        event.put("occurredAt", now.toString());
        event.put("correlationId", correlationId.toString());
        event.set("payload", payload);
        try {
            jdbc.sql("INSERT INTO banking.outbox_events (event_id, event_type, schema_version, aggregate_id, aggregate_version, occurred_at, correlation_id, topic, event_json, status, attempt_count, available_at) VALUES (?, ?, 1, ?, ?, ?, ?, ?, CAST(? AS JSONB), 'PENDING', 0, ?) ON CONFLICT (event_type, aggregate_id, aggregate_version) DO NOTHING")
                    .params(eventId, eventType, aggregateId, aggregateVersion, Timestamp.from(now), correlationId,
                            topic, mapper.writeValueAsString(event), Timestamp.from(now)).update();
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalArgumentException("Could not encode a banking event", error);
        }
        return jdbc.sql("SELECT event_id FROM banking.outbox_events WHERE event_type = ? AND aggregate_id = ? AND aggregate_version = ?")
                .params(eventType, aggregateId, aggregateVersion).query(UUID.class).single();
    }
}
