package com.extream.stream.pagination;

import java.util.List;

/**
 * Unified dual-mode pagination response (Keyset Cursor mode + Shallow Deferred-Join Jump mode).
 */
public record DualModePageResult<T>(
        List<T> records,
        String mode,
        Integer pageNum,
        int pageSize,
        boolean hasNext,
        boolean hasPrev,
        String nextCursor,
        String prevCursor,
        long elapsedMs,
        int maxShallowJumpPage
) {}
