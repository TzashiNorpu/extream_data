package com.extream.stream.core;

import com.extream.stream.annotation.MaskType;
import com.extream.stream.spi.FieldMasker;

/**
 * Default zero-regex, low-allocation sensitive field masker.
 */
public class DefaultFieldMasker implements FieldMasker {

    @Override
    public String mask(String raw, MaskType type) {
        if (raw == null || raw.isEmpty() || type == null || type == MaskType.NONE) {
            return raw;
        }
        int len = raw.length();
        return switch (type) {
            case PHONE -> len >= 7
                    ? raw.substring(0, 3) + "****" + raw.substring(len - 4)
                    : maskMiddle(raw);
            case NAME -> len <= 1
                    ? "*"
                    : (len == 2 ? raw.charAt(0) + "*" : raw.charAt(0) + "*".repeat(len - 2) + raw.charAt(len - 1));
            case ID_CARD -> len >= 10
                    ? raw.substring(0, 4) + "**********" + raw.substring(len - 4)
                    : maskMiddle(raw);
            case BANK_CARD -> len >= 8
                    ? raw.substring(0, 4) + " **** **** " + raw.substring(len - 4)
                    : maskMiddle(raw);
            case EMAIL -> {
                int at = raw.indexOf('@');
                if (at <= 1) {
                    yield "***" + (at >= 0 ? raw.substring(at) : "");
                }
                yield raw.charAt(0) + "***" + raw.substring(at);
            }
            case NONE -> raw;
        };
    }

    private String maskMiddle(String raw) {
        if (raw.length() <= 2) {
            return "**";
        }
        return raw.charAt(0) + "*".repeat(raw.length() - 2) + raw.charAt(raw.length() - 1);
    }
}
