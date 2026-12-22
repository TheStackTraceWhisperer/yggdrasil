package com.yggdrasil.document.engine.op;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.math.BigInteger;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared column-width and row-height bounds, WebSocket sanitizers, and MCP validators (SPEC-TVM-001).
 */
public final class LayoutBounds {
    public static final int MIN_COL_WIDTH_PX = 60;
    public static final int MAX_COL_WIDTH_PX = 800;
    public static final int MIN_ROW_HEIGHT_PX = 24;
    public static final int MAX_ROW_HEIGHT_PX = 400;
    public static final String DEFAULT_COL_WIDTH = "150px";

    private static final int MIN_COL_WIDTH_PCT = 1;
    private static final int MAX_COL_WIDTH_PCT = 100;
    private static final BigInteger MIN_ROW_HEIGHT_BIG = BigInteger.valueOf(MIN_ROW_HEIGHT_PX);
    private static final BigInteger MAX_ROW_HEIGHT_BIG = BigInteger.valueOf(MAX_ROW_HEIGHT_PX);
    private static final Pattern PERCENT_PATTERN = Pattern.compile("^(\\d{1,3})%$");
    private static final Pattern PIXEL_PATTERN = Pattern.compile("^(-?\\d+)px$");

    private LayoutBounds() {}

    public static int clampColWidthPx(int widthPx) {
        return Math.max(MIN_COL_WIDTH_PX, Math.min(MAX_COL_WIDTH_PX, widthPx));
    }

    public static int clampRowHeightPx(int heightPx) {
        return Math.max(MIN_ROW_HEIGHT_PX, Math.min(MAX_ROW_HEIGHT_PX, heightPx));
    }

    public static String sanitizeWsColumnWidth(@Nullable String raw) {
        if (raw == null) {
            return DEFAULT_COL_WIDTH;
        }
        String trimmed = raw.trim();
        Matcher pctMatcher = PERCENT_PATTERN.matcher(trimmed);
        if (pctMatcher.matches()) {
            int pct = Integer.parseInt(pctMatcher.group(1));
            return (pct >= MIN_COL_WIDTH_PCT && pct <= MAX_COL_WIDTH_PCT) ? pct + "%" : DEFAULT_COL_WIDTH;
        }
        Matcher pxMatcher = PIXEL_PATTERN.matcher(trimmed);
        if (pxMatcher.matches()) {
            try {
                return clampColWidthPx(Integer.parseInt(pxMatcher.group(1))) + "px";
            } catch (NumberFormatException ignored) {
                return DEFAULT_COL_WIDTH;
            }
        }
        return DEFAULT_COL_WIDTH;
    }

    public static void sanitizeColumnWidths(ArrayNode colsArr) {
        for (JsonNode col : colsArr) {
            if (col instanceof ObjectNode colObj && colObj.has("width")) {
                JsonNode widthNode = colObj.get("width");
                String raw = (widthNode != null && widthNode.isTextual()) ? widthNode.asText() : null;
                colObj.put("width", sanitizeWsColumnWidth(raw));
            }
        }
    }

    public static String validateMcpColumnWidth(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalidColumnWidth(raw == null ? "" : raw, "Column width cannot be blank.");
        }
        String trimmed = raw.trim();
        Matcher pctMatcher = PERCENT_PATTERN.matcher(trimmed);
        if (pctMatcher.matches()) {
            int pct = Integer.parseInt(pctMatcher.group(1));
            if (pct < MIN_COL_WIDTH_PCT || pct > MAX_COL_WIDTH_PCT) {
                throw invalidColumnWidth(trimmed, "Column percentage width must be between 1% and 100%.");
            }
            return pct + "%";
        }
        Matcher pxMatcher = PIXEL_PATTERN.matcher(trimmed);
        if (pxMatcher.matches()) {
            return validatePixelWidth(trimmed, pxMatcher.group(1));
        }
        throw invalidColumnWidth(trimmed, "Invalid column width '" + trimmed + "'.");
    }

    public static @Nullable Integer validateMcpRowHeight(@Nullable Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof BigInteger bi) {
            if (bi.compareTo(MIN_ROW_HEIGHT_BIG) < 0 || bi.compareTo(MAX_ROW_HEIGHT_BIG) > 0) {
                throw invalidRowHeight(raw);
            }
            return bi.intValueExact();
        }
        if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            long value = ((Number) raw).longValue();
            if (value < MIN_ROW_HEIGHT_PX || value > MAX_ROW_HEIGHT_PX) {
                throw invalidRowHeight(raw);
            }
            return (int) value;
        }
        throw invalidRowHeight(raw);
    }

    private static String validatePixelWidth(String trimmed, String digits) {
        int px;
        try {
            px = Integer.parseInt(digits);
        } catch (NumberFormatException ignored) {
            throw invalidColumnWidth(trimmed, "Column pixel width '" + trimmed + "' is out of range.");
        }
        if (px < MIN_COL_WIDTH_PX || px > MAX_COL_WIDTH_PX) {
            throw invalidColumnWidth(trimmed, "Column pixel width must be between 60px and 800px.");
        }
        return px + "px";
    }

    private static DocServiceException invalidColumnWidth(String width, String message) {
        return new DocServiceException(
                ErrorCode.INVALID_ARGUMENT,
                message,
                Map.of("width", width),
                "Provide an integer pixel width between 60px and 800px, or percentage between 1% and 100%."
        );
    }

    private static DocServiceException invalidRowHeight(Object raw) {
        return new DocServiceException(
                ErrorCode.INVALID_ARGUMENT,
                "Row height must be an integer between " + MIN_ROW_HEIGHT_PX + " and " + MAX_ROW_HEIGHT_PX + " pixels, or null to clear.",
                Map.of("heightPx", String.valueOf(raw)),
                "Pass an integer in [24, 400] or null to reset the row height."
        );
    }
}
