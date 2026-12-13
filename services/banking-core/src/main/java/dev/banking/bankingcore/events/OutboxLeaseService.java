package dev.banking.bankingcore.events;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnExpression("'${banking.accounts.enabled:false}' == 'true' and '${banking.events.kafka.enabled:false}' == 'true'")
public class OutboxLeaseService {
    private final JdbcClient jdbc;
    public OutboxLeaseService(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Transactional
    public List<LeasedEvent> claim(String workerId, int limit) {
        Instant now = Instant.now();
        Instant leaseUntil = now.plusSeconds(30);
        return jdbc.sql("WITH due AS (SELECT event_id FROM banking.outbox_events WHERE status = 'PENDING' AND available_at <= ? AND (locked_until IS NULL OR locked_until < ?) ORDER BY occurred_at, event_id FOR UPDATE SKIP LOCKED LIMIT ?) UPDATE banking.outbox_events event SET lease_owner = ?, locked_until = ?, attempt_count = attempt_count + 1 FROM due WHERE event.event_id = due.event_id RETURNING event.event_id, event.topic, event.aggregate_id, event.event_json::text AS event_json, event.attempt_count")
                .params(Timestamp.from(now), Timestamp.from(now), limit, workerId, Timestamp.from(leaseUntil))
                .query((rs, row) -> new LeasedEvent(rs.getObject("event_id", UUID.class), rs.getString("topic"),
                        rs.getString("aggregate_id"), rs.getString("event_json"), rs.getInt("attempt_count"))).list();
    }

    @Transactional
    public void sent(UUID eventId, String workerId) {
        Instant now = Instant.now();
        jdbc.sql("UPDATE banking.outbox_events SET status = 'SENT', published_at = ?, lease_owner = NULL, locked_until = NULL, last_error_code = NULL WHERE event_id = ? AND status = 'PENDING' AND lease_owner = ?")
                .params(Timestamp.from(now), eventId, workerId).update();
    }

    @Transactional
    public void retry(UUID eventId, String workerId, String errorCode, long delaySeconds) {
        Instant retryAt = Instant.now().plusSeconds(delaySeconds);
        jdbc.sql("UPDATE banking.outbox_events SET available_at = ?, lease_owner = NULL, locked_until = NULL, last_error_code = ? WHERE event_id = ? AND status = 'PENDING' AND lease_owner = ?")
                .params(Timestamp.from(retryAt), errorCode, eventId, workerId).update();
    }

    @Transactional
    public void deadLettered(UUID eventId, String workerId, String errorCode) {
        Instant now = Instant.now();
        jdbc.sql("UPDATE banking.outbox_events SET status = 'DEAD_LETTERED', dead_lettered_at = ?, lease_owner = NULL, locked_until = NULL, last_error_code = ? WHERE event_id = ? AND status = 'PENDING' AND lease_owner = ?")
                .params(Timestamp.from(now), errorCode, eventId, workerId).update();
    }

    public record LeasedEvent(UUID eventId, String topic, String aggregateId, String json, int attempts) {}
}
