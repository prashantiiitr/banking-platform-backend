package dev.banking.notificationservice.events;

import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableKafka
@ConditionalOnProperty(name = "banking.notifications.enabled", havingValue = "true")
class KafkaConsumerConfiguration {
    @Bean
    CommonErrorHandler notificationErrorHandler(KafkaTemplate<String, byte[]> kafka,
            @Value("${banking.events.topics.dlq}") String dlqTopic) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, failure) -> new TopicPartition(dlqTopic, record.partition()));
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 4L));
        handler.addNotRetryableExceptions(InvalidBankingEvent.class);
        return handler;
    }
}
