package com.extream.stream.spi;

import java.util.Locale;

/**
 * Supported streaming export formats.
 */
public enum StreamFormat {
    XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx"),
    PDF("application/pdf", ".pdf"),
    CSV("text/csv; charset=UTF-8", ".csv");

    private final String contentType;
    private final String extension;

    StreamFormat(String contentType, String extension) {
        this.contentType = contentType;
        this.extension = extension;
    }

    public String getContentType() {
        return contentType;
    }

    public String getExtension() {
        return extension;
    }

    public static StreamFormat fromString(String value) {
        if (value == null || value.isBlank()) {
            return XLSX;
        }
        return StreamFormat.valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
