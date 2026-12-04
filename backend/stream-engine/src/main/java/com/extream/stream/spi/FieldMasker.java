package com.extream.stream.spi;

import com.extream.stream.annotation.MaskType;

/**
 * SPI for masking sensitive cell values during streaming export.
 */
public interface FieldMasker {

    String mask(String raw, MaskType type);
}
