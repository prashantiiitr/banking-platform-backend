package dev.banking.customerservice.profile;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record CustomerProfile(UUID id, String displayName, String email, Set<String> roles,
        long version, Instant createdAt, Instant updatedAt) {}
