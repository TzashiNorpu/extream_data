package com.extream.demo.dto;

public record CountResultVO(
        long total,
        boolean cached,
        boolean joinPruned,
        long elapsedMs
) {}
