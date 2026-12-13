package dev.banking.bankingcore.events;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnExpression("'${banking.accounts.enabled:false}' == 'true' and '${banking.events.kafka.enabled:false}' == 'true'")
class OutboxSchedulingConfiguration {}
