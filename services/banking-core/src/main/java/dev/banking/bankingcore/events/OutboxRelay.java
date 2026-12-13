package dev.banking.bankingcore.events;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression("'${banking.accounts.enabled:false}' == 'true' and '${banking.events.kafka.enabled:false}' == 'true'")
public class OutboxRelay {
    private static final Logger LOG = Logger.getLogger(OutboxRelay.class.getName());
    private final String workerId = UUID.randomUUID().toString();
    private final OutboxLeaseService leases;
    private final KafkaTemplate<String, byte[]> kafka;
    private final String dlqTopic;
    private final int batchSize;
    private final int maxAttempts;

    public OutboxRelay(OutboxLeaseService leases, KafkaTemplate<String, byte[]> kafka,
            @Value("${banking.events.outbox.topics.dlq}") String dlqTopic,
            @Value("${banking.events.outbox.batch-size}") int batchSize,
            @Value("${banking.events.outbox.max-attempts}") int maxAttempts) {
        this.leases = leases; this.kafka = kafka; this.dlqTopic = dlqTopic;
        this.batchSize = batchSize; this.maxAttempts = maxAttempts;
    }

    @Scheduled(fixedDelayString = "${banking.events.outbox.poll-interval}")
    public void publishDueEvents() {
        for (var event : leases.claim(workerId, batchSize)) publish(event);
    }

    private void publish(OutboxLeaseService.LeasedEvent event) {
        try {
            send(event.topic(), event.aggregateId(), event.json());
            leases.sent(event.eventId(), workerId);
        } catch (Exception failure) {
            String errorCode = failure.getClass().getSimpleName();
            if (event.attempts() >= maxAttempts) {
                try {
                    send(dlqTopic, event.aggregateId(), event.json());
                    leases.deadLettered(event.eventId(), workerId, errorCode);
                } catch (Exception dlqFailure) {
                    leases.retry(event.eventId(), workerId, dlqFailure.getClass().getSimpleName(), backoff(event.attempts()));
                    LOG.log(Level.WARNING, "Outbox event {0} could not reach the dead-letter topic", event.eventId());
                }
                return;
            }
            leases.retry(event.eventId(), workerId, errorCode, backoff(event.attempts()));
            LOG.log(Level.WARNING, "Outbox event {0} will be retried", event.eventId());
        }
    }

    private void send(String topic, String key, String json) throws Exception {
        kafka.send(topic, key, json.getBytes(StandardCharsets.UTF_8)).get(10, TimeUnit.SECONDS);
    }

    private long backoff(int attempt) {
        return Math.min(1L << Math.min(Math.max(attempt - 1, 0), 8), 300L);
    }
}
