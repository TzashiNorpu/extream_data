package com.extream.stream.core;

import com.extream.stream.spi.ExportTicketStore;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory Caffeine implementation of {@link ExportTicketStore}.
 * Tickets expire automatically after TTL and are removed atomically on first consumption.
 */
public class CaffeineExportTicketStore implements ExportTicketStore {

    private final Cache<String, ExportTicketPayload> cache;

    public CaffeineExportTicketStore(long ttlSeconds) {
        this.cache = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterWrite(Duration.ofSeconds(Math.max(10, ttlSeconds)))
                .build();
    }

    @Override
    public String createTicket(ExportTicketPayload payload) {
        String ticketId = UUID.randomUUID().toString().replace("-", "");
        cache.put(ticketId, payload);
        return ticketId;
    }

    @Override
    public Optional<ExportTicketPayload> consumeTicket(String ticketId) {
        if (ticketId == null || ticketId.isBlank()) {
            return Optional.empty();
        }
        ExportTicketPayload payload = cache.asMap().remove(ticketId);
        return Optional.ofNullable(payload);
    }
}
