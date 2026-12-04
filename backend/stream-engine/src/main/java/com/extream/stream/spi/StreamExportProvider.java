package com.extream.stream.spi;

import java.util.function.Consumer;

/**
 * Core SPI implemented by business modules to plug any multi-table query into stream-engine.
 *
 * @param <Q> query parameter DTO type
 * @param <R> exported row VO/DTO type annotated with {@link com.extream.stream.annotation.StreamColumn}
 */
public interface StreamExportProvider<Q, R> {

    /** Unique business identifier, e.g. "order-details". */
    String bizType();

    /** Human-readable report title used in file names and PDF headers. */
    String displayName();

    /** Query DTO class for JSON deserialization. */
    Class<Q> queryClass();

    /** Exported row VO class annotated with @StreamColumn. */
    Class<R> rowClass();

    /**
     * Executes a pure streaming query and pushes each row directly into {@code rowConsumer}.
     * Implementations MUST NOT accumulate rows into a List; use MyBatis ResultHandler with
     * ResultSetType.FORWARD_ONLY and fetchSize = Integer.MIN_VALUE.
     */
    void streamQuery(Q query, Consumer<R> rowConsumer);

    /**
     * Optional human-readable filter summary shown in PDF report header/footer.
     */
    default String describeFilters(Q query) {
        return "";
    }
}
