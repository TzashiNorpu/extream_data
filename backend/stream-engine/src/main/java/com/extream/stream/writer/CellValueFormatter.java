package com.extream.stream.writer;

import com.extream.stream.annotation.MaskType;
import com.extream.stream.core.ResolvedColumn;
import com.extream.stream.spi.FieldMasker;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;

/**
 * Shared low-allocation cell formatting helper for XLSX/PDF/CSV streaming writers.
 */
public final class CellValueFormatter {

    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    private CellValueFormatter() {}

    public static String formatAsText(Object raw, ResolvedColumn col, FieldMasker masker, boolean maskEnabled) {
        if (raw == null) {
            return "";
        }
        String text;
        if (raw instanceof String s) {
            text = s;
        } else if (raw instanceof LocalDateTime ldt) {
            text = col.getDateTimeFormatter().format(ldt);
        } else if (raw instanceof LocalDate ld) {
            text = ISO_DATE.format(ld);
        } else if (raw instanceof TemporalAccessor ta) {
            text = col.getDateTimeFormatter().format(ta);
        } else if (raw instanceof BigDecimal bd) {
            text = bd.toPlainString();
        } else {
            text = raw.toString();
        }
        if (maskEnabled && col.getMaskType() != MaskType.NONE && masker != null) {
            return masker.mask(text, col.getMaskType());
        }
        return text;
    }

    public static boolean isNumericUnmasked(Object raw, ResolvedColumn col, boolean maskEnabled) {
        if (raw == null) {
            return false;
        }
        if (maskEnabled && col.getMaskType() != MaskType.NONE) {
            return false;
        }
        if (raw instanceof BigDecimal || raw instanceof Integer || raw instanceof Long || raw instanceof Short) {
            return true;
        }
        if (raw instanceof Double d) {
            return Double.isFinite(d);
        }
        if (raw instanceof Float f) {
            return Float.isFinite(f);
        }
        return false;
    }
}
