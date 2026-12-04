package com.extream.demo.mapper.primary;

import com.extream.demo.dto.OrderDetailRowVO;
import com.extream.demo.dto.OrderFilterQuery;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * OLTP query mapper bound exclusively to {@code primaryDataSource}.
 * Never competes with long-running streaming export connections.
 */
@Mapper
public interface OrderQueryMapper {

    /**
     * Keyset cursor forward page (ORDER BY order_created_at DESC, item_id DESC LIMIT limit).
     */
    List<OrderDetailRowVO> selectCursorNext(@Param("q") OrderFilterQuery query,
                                            @Param("cursorTime") LocalDateTime cursorTime,
                                            @Param("cursorId") Long cursorId,
                                            @Param("limit") int limit);

    /**
     * Keyset cursor backward page (ORDER BY order_created_at ASC, item_id ASC LIMIT limit).
     */
    List<OrderDetailRowVO> selectCursorPrev(@Param("q") OrderFilterQuery query,
                                            @Param("cursorTime") LocalDateTime cursorTime,
                                            @Param("cursorId") Long cursorId,
                                            @Param("limit") int limit);

    /**
     * Shallow-page Deferred Join pagination (subquery scans compact index keys first, outer joins 3 tables).
     */
    List<OrderDetailRowVO> selectShallowDeferredJoin(@Param("q") OrderFilterQuery query,
                                                     @Param("offset") int offset,
                                                     @Param("limit") int limit);

    /**
     * Smart pruned COUNT(*) — omits joins to t_order / t_customer when their filters are absent.
     */
    long countSmart(@Param("q") OrderFilterQuery query,
                    @Param("joinOrder") boolean joinOrder,
                    @Param("joinCustomer") boolean joinCustomer);
}
