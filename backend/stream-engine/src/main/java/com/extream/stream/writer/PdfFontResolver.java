package com.extream.stream.writer;

import com.lowagie.text.pdf.BaseFont;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Resolves a CJK-capable {@link BaseFont} for OpenPDF across macOS, Linux, Windows, and custom font paths.
 */
public final class PdfFontResolver {

    private static final Logger log = LoggerFactory.getLogger(PdfFontResolver.class);

    private static final List<String> SYSTEM_CJK_CANDIDATES = List.of(
            // macOS
            "/System/Library/Fonts/PingFang.ttc,0",
            "/System/Library/Fonts/STHeiti Light.ttc,0",
            "/System/Library/Fonts/Supplemental/Songti.ttc,0",
            "/System/Library/Fonts/Hiragino Sans GB.ttc,0",
            // Linux (Ubuntu/Debian/CentOS/Alpine Docker)
            "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc,0",
            "/usr/share/fonts/noto-cjk/NotoSansCJK-Regular.ttc,0",
            "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc,0",
            "/usr/share/fonts/truetype/wqy/wqy-microhei.ttc,0",
            "/usr/share/fonts/wqy-zenhei/wqy-zenhei.ttc,0",
            // Windows
            "C:/Windows/Fonts/msyh.ttc,0",
            "C:/Windows/Fonts/simsun.ttc,0"
    );

    private PdfFontResolver() {}

    public static BaseFont resolveBaseFont(String configuredFontPath) {
        // 1. Explicit user-configured path (classpath or filesystem)
        if (configuredFontPath != null && !configuredFontPath.isBlank()) {
            BaseFont custom = tryLoadPath(configuredFontPath.trim());
            if (custom != null) {
                return custom;
            }
            log.warn("Configured PDF font '{}' could not be loaded; falling back to auto-discovery.", configuredFontPath);
        }

        // 2. Bundled classpath font (optional drop-in resources/fonts/NotoSansSC-Regular.ttf)
        BaseFont bundled = tryLoadClasspath("fonts/NotoSansSC-Regular.ttf");
        if (bundled != null) {
            return bundled;
        }

        // 3. OS system CJK font auto-discovery
        for (String candidate : SYSTEM_CJK_CANDIDATES) {
            String filePart = candidate.contains(",") ? candidate.substring(0, candidate.indexOf(',')) : candidate;
            if (Files.exists(Path.of(filePart))) {
                try {
                    return BaseFont.createFont(candidate, BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
                } catch (Exception e) {
                    log.debug("Failed loading candidate system font {}: {}", candidate, e.getMessage());
                }
            }
        }

        // 4. Built-in Helvetica fallback (never crashes even on bare container images)
        try {
            log.warn("No CJK TTF/TTC font found on host; falling back to Helvetica (configure stream.export.pdf-font-path for Chinese glyphs).");
            return BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize fallback PDF font", e);
        }
    }

    private static BaseFont tryLoadPath(String path) {
        if (path.startsWith("classpath:")) {
            return tryLoadClasspath(path.substring("classpath:".length()));
        }
        try {
            String filePart = path.contains(",") ? path.substring(0, path.indexOf(',')) : path;
            if (Files.exists(Path.of(filePart))) {
                return BaseFont.createFont(path, BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
            }
        } catch (Exception e) {
            log.debug("Could not load font from path {}: {}", path, e.getMessage());
        }
        return null;
    }

    private static BaseFont tryLoadClasspath(String resourcePath) {
        try {
            ClassPathResource resource = new ClassPathResource(resourcePath);
            if (resource.exists()) {
                try (InputStream is = resource.getInputStream()) {
                    byte[] bytes = is.readAllBytes();
                    return BaseFont.createFont(resourcePath, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, bytes, null);
                }
            }
        } catch (Exception e) {
            log.debug("Could not load classpath font {}: {}", resourcePath, e.getMessage());
        }
        return null;
    }
}
