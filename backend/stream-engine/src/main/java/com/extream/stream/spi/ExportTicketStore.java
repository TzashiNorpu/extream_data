package com.extream.stream.spi;

import com.extream.stream.core.ExportTicketPayload;

import java.util.Optional;

/**
 * SPI for storing short-lived one-time export tickets (fallback channel for Safari/Firefox/HTTP).
 * Default implementation uses in-memory Caffeine; swap in a Redis implementation for multi-node deployments.
 */
public interface ExportTicketStore {

    String createTicket(ExportTicketPayload payload);

    /**
     * Atomically retrieves and removes the ticket (strictly one-time use).
     */
    Optional<ExportTicketPayload> consumeTicket(String ticketId);
}
