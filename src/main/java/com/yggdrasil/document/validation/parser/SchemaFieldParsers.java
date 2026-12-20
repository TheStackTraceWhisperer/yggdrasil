package com.yggdrasil.document.validation.parser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Strict scalar parsers for numeric, ISO date, and enum schema fields.
 */
public final class SchemaFieldParsers {
    public static final Pattern NUMBER_PATTERN = Pattern.compile("^[-+]?(\\d+\\.?\\d*|\\.\\d+)$");
    public static final Pattern DATE_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    private SchemaFieldParsers() {}

    public static String textField(JsonNode obj, String field) {
        JsonNode val = obj.get(field);
        return (val == null || val.isNull()) ? "" : val.asText("").trim();
    }

    public static @Nullable LocalDate parseStrictIsoDate(String raw) {
        if (!DATE_PATTERN.matcher(raw).matches()) {
            return null;
        }
        try {
            return LocalDate.parse(raw);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public static LocalDate requireIsoDate(String raw, String field) {
        LocalDate parsed = parseStrictIsoDate(raw);
        if (parsed == null) {
            throw invalidArg("Invalid " + field + " '" + raw + "'. Expected valid YYYY-MM-DD.", Map.of(field, raw), "Use a valid calendar date formatted as YYYY-MM-DD.");
        }
        return parsed;
    }

    public static double requireFiniteNumber(String raw, String fieldName) {
        if (!NUMBER_PATTERN.matcher(raw).matches()) {
            throw invalidArg("Invalid " + fieldName + " value '" + raw + "'.", Map.of(fieldName, raw), "Provide a valid numeric string or empty string.");
        }
        try {
            double value = Double.parseDouble(raw);
            if (!Double.isFinite(value)) {
                throw new NumberFormatException("non-finite");
            }
            return value;
        } catch (NumberFormatException e) {
            throw invalidArg("Invalid " + fieldName + " value '" + raw + "'.", Map.of(fieldName, raw), "Provide a finite numeric value.");
        }
    }

    public static List<String> parseEnumOptions(@Nullable JsonNode optsNode) {
        if (!(optsNode instanceof ArrayNode optsArr)) {
            throw invalidArg("Enum schema requires a non-empty 'enumOptions' array.", Map.of("type", "enum"), "Provide enumOptions with at least one non-blank string.");
        }
        Set<String> dedup = new LinkedHashSet<>();
        for (JsonNode item : optsArr) {
            addEnumOption(dedup, item);
        }
        if (dedup.isEmpty()) {
            throw invalidArg("Enum schema 'enumOptions' must contain at least one non-blank option after trimming.", Map.of("type", "enum"), "Provide at least one non-blank string in enumOptions.");
        }
        return new ArrayList<>(dedup);
    }

    private static void addEnumOption(Set<String> target, @Nullable JsonNode item) {
        if (item == null || item.isNull() || item.isObject() || item.isArray()) {
            throw invalidArg("enumOptions entries must be scalar strings.", Map.of("type", "enum"), "Provide non-blank string values in enumOptions.");
        }
        String trimmed = item.asText("").trim();
        if (!trimmed.isEmpty()) {
            target.add(trimmed);
        }
    }

    public static DocServiceException invalidArg(String message, Map<String, Object> details, String suggestion) {
        return new DocServiceException(ErrorCode.INVALID_ARGUMENT, message, details, suggestion);
    }
}
