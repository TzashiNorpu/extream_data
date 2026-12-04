package com.extream.stream.core;

import com.extream.stream.spi.StreamFormat;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * Payload stored behind a short-lived one-time export ticket.
 */
public record ExportTicketPayload(
        String taskId,
        String bizType,
        StreamFormat format,
        List<String> columns,
        boolean maskEnabled,
        String fileName,
        JsonNode query
) {}
