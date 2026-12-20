package com.yggdrasil.document.validation.value;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.yggdrasil.document.validation.parser.SchemaFieldParsers;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Pure per-type cell value validation rules matching index.html semantics (EC-12, EC-16).
 */
public final class CellValueRules {
    private static final Set<String> BOOLEAN_VALUES = Set.of("true", "false", "yes", "no", "1", "0");

    private CellValueRules() {}

    public static Optional<String> validateBoolean(String raw) {
        return BOOLEAN_VALUES.contains(raw.toLowerCase(Locale.ROOT))
                ? Optional.empty()
                : Optional.of("\"" + raw + "\" is not a boolean (true/false)");
    }

    public static Optional<String> validateNumber(String raw, JsonNode schema) {
        if (!SchemaFieldParsers.NUMBER_PATTERN.matcher(raw).matches()) {
            return Optional.of("\"" + raw + "\" is not a valid number");
        }
        double num = Double.parseDouble(raw);
        if (!Double.isFinite(num)) {
            return Optional.of("\"" + raw + "\" is not a valid number");
        }
        if (schema.path("integerOnly").asBoolean(false) && Math.rint(num) != num) {
            return Optional.of(raw + " must be an integer");
        }
        String minStr = SchemaFieldParsers.textField(schema, "minNum");
        if (!minStr.isEmpty() && num < Double.parseDouble(minStr)) {
            return Optional.of("Value " + raw + " is below min " + minStr);
        }
        String maxStr = SchemaFieldParsers.textField(schema, "maxNum");
        if (!maxStr.isEmpty() && num > Double.parseDouble(maxStr)) {
            return Optional.of("Value " + raw + " exceeds max " + maxStr);
        }
        return Optional.empty();
    }

    public static Optional<String> validateEnum(String raw, JsonNode schema) {
        if (!(schema.get("enumOptions") instanceof ArrayNode arr) || arr.isEmpty()) {
            return Optional.empty();
        }
        List<String> allowed = new ArrayList<>();
        for (JsonNode opt : arr) {
            String optText = opt.asText("");
            allowed.add(optText);
            if (optText.equals(raw)) {
                return Optional.empty();
            }
        }
        return Optional.of("\"" + raw + "\" is not in allowed options (" + String.join(", ", allowed) + ")");
    }

    public static Optional<String> validateDate(String raw, JsonNode schema) {
        LocalDate date = SchemaFieldParsers.parseStrictIsoDate(raw);
        if (date == null) {
            return Optional.of("\"" + raw + "\" is not a valid YYYY-MM-DD date");
        }
        String minDateStr = SchemaFieldParsers.textField(schema, "minDate");
        LocalDate minDate = minDateStr.isEmpty() ? null : SchemaFieldParsers.parseStrictIsoDate(minDateStr);
        if (minDate != null && date.isBefore(minDate)) {
            return Optional.of("Date " + raw + " is before min " + minDateStr);
        }
        String maxDateStr = SchemaFieldParsers.textField(schema, "maxDate");
        LocalDate maxDate = maxDateStr.isEmpty() ? null : SchemaFieldParsers.parseStrictIsoDate(maxDateStr);
        if (maxDate != null && date.isAfter(maxDate)) {
            return Optional.of("Date " + raw + " is after max " + maxDateStr);
        }
        return Optional.empty();
    }
}
