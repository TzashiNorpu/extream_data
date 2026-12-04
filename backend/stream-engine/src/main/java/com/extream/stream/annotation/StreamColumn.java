package com.extream.stream.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares metadata for a field participating in pure streaming exports (XLSX/PDF/CSV).
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface StreamColumn {

    /** Column header title shown in Excel/PDF/CSV and frontend column picker. */
    String title();

    /** Display order (ascending). */
    int order() default 100;

    /** Suggested character width (used for Excel column widths and PDF relative column weights). */
    int width() default 18;

    /** Optional date/time format pattern (defaults to yyyy-MM-dd HH:mm:ss). */
    String datePattern() default "yyyy-MM-dd HH:mm:ss";

    /** Optional numeric display style hint: "currency", "integer", or "". */
    String numberStyle() default "";

    /** Sensitive field masking strategy when export masking is enabled. */
    MaskType mask() default MaskType.NONE;

    /** Whether this column is selected by default in frontend export dialog. */
    boolean defaultSelected() default true;

    /** Alignment hint: LEFT, CENTER, RIGHT. */
    String align() default "LEFT";
}
