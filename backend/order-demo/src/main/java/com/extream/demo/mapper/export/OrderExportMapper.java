package com.extream.demo.mapper.export;

import com.extream.demo.dto.OrderDetailRowVO;
import com.extream.demo.dto.OrderFilterQuery;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.mapping.ResultSetType;
import org.apache.ibatis.session.ResultHandler;

/**
 * Pure streaming export mapper bound exclusively to {@code exportDataSource}.
 * Uses {@code ResultSetType.FORWARD_ONLY}, {@code flushCache = TRUE}, and
 * {@link com.extream.stream.core.StatementCancelInterceptor} (fetchSize = Integer.MIN_VALUE).
 */
@Mapper
public interface OrderExportMapper {

    @Options(
            resultSetType = ResultSetType.FORWARD_ONLY,
            flushCache = Options.FlushCachePolicy.TRUE
    )
    void streamOrderDetails(@Param("q") OrderFilterQuery query,
                            ResultHandler<OrderDetailRowVO> handler);
}
