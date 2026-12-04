package com.extream.demo.service;

import com.extream.demo.dto.CountResultVO;
import com.extream.demo.dto.OrderDetailRowVO;
import com.extream.demo.dto.OrderFilterQuery;
import com.extream.demo.dto.OrderPageRequest;
import com.extream.demo.mapper.primary.OrderQueryMapper;
import com.extream.stream.autoconfigure.StreamEngineProperties;
import com.extream.stream.pagination.CursorCodec;
import com.extream.stream.pagination.DualModePageResult;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Dual-mode pagination service (Keyset Cursor + Shallow Deferred Join) with decoupled,
 * join-pruned, Caffeine-cached total count queries.
 */
@Service
public class OrderQueryService {

    private final OrderQueryMapper queryMapper;
    private final CursorCodec cursorCodec;
    private final StreamEngineProperties properties;
    private final Cache<String, Long> countCache;

    public OrderQueryService(OrderQueryMapper queryMapper,
                             CursorCodec cursorCodec,
                             StreamEngineProperties properties) {
        this.queryMapper = queryMapper;
        this.cursorCodec = cursorCodec;
        this.properties = properties;
        this.countCache = Caffeine.newBuilder()
                .maximumSize(2000)
                .expireAfterWrite(Duration.ofSeconds(60))
                .build();
    }

    public DualModePageResult<OrderDetailRowVO> queryPage(OrderPageRequest req) {
        long startNs = System.nanoTime();
        int pageSize = clamp(req.getPageSize(), 10, 200, 50);
        OrderFilterQuery filter = req.getFilter();
        int maxJump = properties.getMaxShallowJumpPage();

        boolean useOffset = "OFFSET".equalsIgnoreCase(req.getMode());
        if (useOffset) {
            int pageNum = req.getPageNum() == null ? 1 : Math.max(1, req.getPageNum());
            if (pageNum > maxJump) {
                throw new IllegalArgumentException(
                        "浅页跳页上限为第 " + maxJump + " 页，更深数据请使用游标「下一页」毫秒级深翻");
            }
            return executeShallowOffset(filter, pageNum, pageSize, maxJump, startNs);
        }
        return executeCursorPage(filter, req.getCursor(), req.getDirection(), pageSize, maxJump, startNs);
    }

    private DualModePageResult<OrderDetailRowVO> executeCursorPage(OrderFilterQuery filter,
                                                                   String cursor,
                                                                   String direction,
                                                                   int pageSize,
                                                                   int maxJump,
                                                                   long startNs) {
        boolean isPrev = "PREV".equalsIgnoreCase(direction) && cursor != null && !cursor.isBlank();
        CursorCodec.CursorToken token = (cursor != null && !cursor.isBlank()) ? cursorCodec.decode(cursor) : null;
        int fetchLimit = pageSize + 1;

        List<OrderDetailRowVO> fetched;
        boolean hasNext;
        boolean hasPrev;

        if (isPrev) {
            fetched = new ArrayList<>(queryMapper.selectCursorPrev(
                    filter, token.timestamp(), token.id(), fetchLimit));
            boolean hasMoreBefore = fetched.size() > pageSize;
            if (hasMoreBefore) {
                fetched = new ArrayList<>(fetched.subList(0, pageSize));
            }
            Collections.reverse(fetched);
            hasPrev = hasMoreBefore;
            hasNext = !fetched.isEmpty();
        } else {
            fetched = new ArrayList<>(queryMapper.selectCursorNext(
                    filter,
                    token != null ? token.timestamp() : null,
                    token != null ? token.id() : null,
                    fetchLimit));
            hasNext = fetched.size() > pageSize;
            if (hasNext) {
                fetched = new ArrayList<>(fetched.subList(0, pageSize));
            }
            hasPrev = token != null;
        }

        fetched.forEach(OrderLabelEnricher::enrich);

        String nextCursor = null;
        String prevCursor = null;
        if (!fetched.isEmpty()) {
            OrderDetailRowVO first = fetched.get(0);
            OrderDetailRowVO last = fetched.get(fetched.size() - 1);
            if (hasPrev) {
                prevCursor = cursorCodec.encode(first.getOrderCreatedAt(), first.getItemId());
            }
            if (hasNext) {
                nextCursor = cursorCodec.encode(last.getOrderCreatedAt(), last.getItemId());
            }
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new DualModePageResult<>(
                fetched, "CURSOR", token == null ? 1 : null, pageSize,
                hasNext, hasPrev, nextCursor, prevCursor, elapsedMs, maxJump
        );
    }

    private DualModePageResult<OrderDetailRowVO> executeShallowOffset(OrderFilterQuery filter,
                                                                      int pageNum,
                                                                      int pageSize,
                                                                      int maxJump,
                                                                      long startNs) {
        int offset = (pageNum - 1) * pageSize;
        List<OrderDetailRowVO> fetched = new ArrayList<>(
                queryMapper.selectShallowDeferredJoin(filter, offset, pageSize + 1));
        boolean hasNext = fetched.size() > pageSize;
        if (hasNext) {
            fetched = new ArrayList<>(fetched.subList(0, pageSize));
        }
        boolean hasPrev = pageNum > 1;
        fetched.forEach(OrderLabelEnricher::enrich);

        String nextCursor = null;
        String prevCursor = null;
        if (!fetched.isEmpty()) {
            OrderDetailRowVO first = fetched.get(0);
            OrderDetailRowVO last = fetched.get(fetched.size() - 1);
            if (hasPrev) {
                prevCursor = cursorCodec.encode(first.getOrderCreatedAt(), first.getItemId());
            }
            if (hasNext) {
                nextCursor = cursorCodec.encode(last.getOrderCreatedAt(), last.getItemId());
            }
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new DualModePageResult<>(
                fetched, "OFFSET", pageNum, pageSize,
                hasNext, hasPrev, nextCursor, prevCursor, elapsedMs, maxJump
        );
    }

    public CountResultVO countAsync(OrderFilterQuery filter) {
        long startNs = System.nanoTime();
        OrderFilterQuery effective = filter == null ? new OrderFilterQuery() : filter;
        boolean joinOrder = effective.hasOrderTableFilters();
        boolean joinCustomer = effective.hasCustomerTableFilters();
        boolean pruned = !(joinOrder && joinCustomer);

        String key = effective.cacheKey();
        Long cached = countCache.getIfPresent(key);
        if (cached != null) {
            return new CountResultVO(cached, true, pruned, (System.nanoTime() - startNs) / 1_000_000L);
        }
        long total = queryMapper.countSmart(effective, joinOrder, joinCustomer);
        countCache.put(key, total);
        return new CountResultVO(total, false, pruned, (System.nanoTime() - startNs) / 1_000_000L);
    }

    public void invalidateCountCache() {
        countCache.invalidateAll();
    }

    private static int clamp(Integer value, int min, int max, int fallback) {
        if (value == null) return fallback;
        return Math.max(min, Math.min(max, value));
    }
}
