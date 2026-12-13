package dev.banking.notificationservice.events;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

record BankingEvent(UUID eventId, String eventType, int schemaVersion, String aggregateId,
        long aggregateVersion, Instant occurredAt, UUID correlationId, JsonNode payload) {}
