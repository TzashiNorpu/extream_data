package com.extream.stream.core;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * MyBatis interceptor active during streaming exports:
 * <ol>
 *   <li>On {@code prepare}: enforces the configured streaming {@code fetchSize}
 *       (default {@link Integer#MIN_VALUE} for OceanBase 4.3.5 / MySQL Connector/J row-by-row streaming).</li>
 *   <li>On {@code query}: registers the live JDBC {@link Statement} into {@link ExportExecutionContext}
 *       so client disconnects or Cancel API calls immediately invoke {@code Statement.cancel()}.</li>
 * </ol>
 */
@Intercepts({
        @Signature(
                type = StatementHandler.class,
                method = "prepare",
                args = {Connection.class, Integer.class}
        ),
        @Signature(
                type = StatementHandler.class,
                method = "query",
                args = {Statement.class, ResultHandler.class}
        )
})
public class StatementCancelInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(StatementCancelInterceptor.class);

    private final int streamingFetchSize;

    public StatementCancelInterceptor() {
        this(Integer.MIN_VALUE);
    }

    public StatementCancelInterceptor(int streamingFetchSize) {
        this.streamingFetchSize = streamingFetchSize;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        ExportExecutionContext ctx = ExportExecutionContext.current();
        if (ctx == null) {
            return invocation.proceed();
        }
        String method = invocation.getMethod().getName();
        if ("prepare".equals(method)) {
            Statement stmt = (Statement) invocation.proceed();
            applyStreamingFetchSize(stmt);
            return stmt;
        }
        // query(Statement, ResultHandler)
        Statement statement = (Statement) invocation.getArgs()[0];
        ctx.attachStatement(statement);
        try {
            return invocation.proceed();
        } finally {
            ctx.detachStatement();
        }
    }

    private void applyStreamingFetchSize(Statement stmt) {
        if (stmt == null) {
            return;
        }
        try {
            stmt.setFetchSize(streamingFetchSize);
        } catch (SQLException e) {
            // Graceful fallback for drivers (e.g. H2 in unit tests) that reject Integer.MIN_VALUE
            log.debug("Driver rejected fetchSize={}, falling back to 1000: {}", streamingFetchSize, e.getMessage());
            try {
                stmt.setFetchSize(1000);
            } catch (SQLException ignored) {
                // Keep driver default
            }
        }
    }
}
