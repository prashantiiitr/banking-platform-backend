package dev.banking.notificationservice.events;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "banking.notifications.enabled", havingValue = "true")
public class NotificationEventListener {
    private final NotificationEventService service;
    public NotificationEventListener(NotificationEventService service) { this.service = service; }

    @KafkaListener(topics = {"${banking.events.topics.accounts}", "${banking.events.topics.payments}"},
            autoStartup = "${BANKING_EVENTS_KAFKA_ENABLED:false}")
    public void receive(byte[] event) { service.receive(event); }
}
