package com.extream.stream.core;

/**
 * Thrown (fast-fail HTTP 429) when concurrent streaming export slots are saturated.
 */
public class TooManyExportsException extends RuntimeException {

    private final int maxConcurrent;

    public TooManyExportsException(int maxConcurrent) {
        super("当前流式导出并发已达上限 (" + maxConcurrent + ")，请稍后重试");
        this.maxConcurrent = maxConcurrent;
    }

    public int getMaxConcurrent() {
        return maxConcurrent;
    }
}
