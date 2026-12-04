package com.extream.stream.core;

import com.extream.stream.annotation.MaskType;

import java.lang.invoke.MethodHandle;
import java.time.format.DateTimeFormatter;

/**
 * Compiled column descriptor using MethodHandle for near-zero reflection overhead across 10M+ rows.
 */
public class ResolvedColumn {

    private final String fieldName;
    private final String title;
    private final int order;
    private final int width;
    private final String datePattern;
    private final DateTimeFormatter dateTimeFormatter;
    private final String numberStyle;
    private final MaskType maskType;
    private final boolean defaultSelected;
    private final String align;
    private final Class<?> fieldType;
    private final MethodHandle getter;

    public ResolvedColumn(String fieldName,
                          String title,
                          int order,
                          int width,
                          String datePattern,
                          String numberStyle,
                          MaskType maskType,
                          boolean defaultSelected,
                          String align,
                          Class<?> fieldType,
                          MethodHandle getter) {
        this.fieldName = fieldName;
        this.title = title;
        this.order = order;
        this.width = width;
        this.datePattern = datePattern;
        this.dateTimeFormatter = (datePattern != null && !datePattern.isBlank())
                ? DateTimeFormatter.ofPattern(datePattern)
                : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        this.numberStyle = numberStyle == null ? "" : numberStyle;
        this.maskType = maskType == null ? MaskType.NONE : maskType;
        this.defaultSelected = defaultSelected;
        this.align = align == null ? "LEFT" : align;
        this.fieldType = fieldType;
        this.getter = getter;
    }

    public Object extractValue(Object row) {
        if (row == null) {
            return null;
        }
        try {
            return getter.invoke(row);
        } catch (Throwable e) {
            throw new IllegalStateException("Failed to extract field '" + fieldName + "'", e);
        }
    }

    public String getFieldName() {
        return fieldName;
    }

    public String getTitle() {
        return title;
    }

    public int getOrder() {
        return order;
    }

    public int getWidth() {
        return width;
    }

    public String getDatePattern() {
        return datePattern;
    }

    public DateTimeFormatter getDateTimeFormatter() {
        return dateTimeFormatter;
    }

    public String getNumberStyle() {
        return numberStyle;
    }

    public MaskType getMaskType() {
        return maskType;
    }

    public boolean isDefaultSelected() {
        return defaultSelected;
    }

    public String getAlign() {
        return align;
    }

    public Class<?> getFieldType() {
        return fieldType;
    }
}
