package com.yggdrasil.document.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.validation.parser.SchemaFieldParsers;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Validates and normalizes column schema definitions (EC-16).
 */
@Component
public class SchemaConfigValidator {
    private static final Set<String> VALID_TYPES = Set.of("freeform", "number", "enum", "date", "boolean");

    public ObjectNode validateAndNormalizeSchema(@Nullable JsonNode rawSchema, ObjectMapper mapper) {
        if (!(rawSchema instanceof ObjectNode schemaObj)) {
            throw SchemaFieldParsers.invalidArg(
                    "Schema must be a JSON object.",
                    Map.of(),
                    "Provide an object with a 'type' field: freeform, number, enum, date, or boolean."
            );
        }

        String type = schemaObj.path("type").asText("").trim().toLowerCase(Locale.ROOT);
        if (!VALID_TYPES.contains(type)) {
            throw SchemaFieldParsers.invalidArg(
                    "Unknown schema type '" + type + "'.",
                    Map.of("type", type, "allowedTypes", VALID_TYPES),
                    "Use one of: freeform, number, enum, date, boolean."
            );
        }

        String minNum = "number".equals(type) ? SchemaFieldParsers.textField(schemaObj, "minNum") : "";
        String maxNum = "number".equals(type) ? SchemaFieldParsers.textField(schemaObj, "maxNum") : "";
        String minDate = "date".equals(type) ? SchemaFieldParsers.textField(schemaObj, "minDate") : "";
        String maxDate = "date".equals(type) ? SchemaFieldParsers.textField(schemaObj, "maxDate") : "";
        boolean integerOnly = "number".equals(type) && schemaObj.path("integerOnly").asBoolean(false);
        List<String> enumOptions = "enum".equals(type) ? SchemaFieldParsers.parseEnumOptions(schemaObj.get("enumOptions")) : List.of();

        if ("number".equals(type)) {
            validateNumberBounds(minNum, maxNum);
        } else if ("date".equals(type)) {
            validateDateBounds(minDate, maxDate);
        }
        return buildNormalized(mapper, type, minNum, maxNum, integerOnly, enumOptions, minDate, maxDate);
    }

    private void validateNumberBounds(String minNum, String maxNum) {
        Double minVal = minNum.isEmpty() ? null : SchemaFieldParsers.requireFiniteNumber(minNum, "minNum");
        Double maxVal = maxNum.isEmpty() ? null : SchemaFieldParsers.requireFiniteNumber(maxNum, "maxNum");
        if (minVal != null && maxVal != null && minVal > maxVal) {
            throw SchemaFieldParsers.invalidArg(
                    "Schema minNum (" + minNum + ") cannot exceed maxNum (" + maxNum + ").",
                    Map.of("minNum", minNum, "maxNum", maxNum),
                    "Ensure minNum <= maxNum."
            );
        }
    }

    private void validateDateBounds(String minDate, String maxDate) {
        LocalDate minVal = minDate.isEmpty() ? null : SchemaFieldParsers.requireIsoDate(minDate, "minDate");
        LocalDate maxVal = maxDate.isEmpty() ? null : SchemaFieldParsers.requireIsoDate(maxDate, "maxDate");
        if (minVal != null && maxVal != null && minVal.isAfter(maxVal)) {
            throw SchemaFieldParsers.invalidArg(
                    "Schema minDate (" + minDate + ") cannot be after maxDate (" + maxDate + ").",
                    Map.of("minDate", minDate, "maxDate", maxDate),
                    "Ensure minDate <= maxDate."
            );
        }
    }

    private ObjectNode buildNormalized(
            ObjectMapper mapper,
            String type,
            String minNum,
            String maxNum,
            boolean integerOnly,
            List<String> enumOptions,
            String minDate,
            String maxDate
    ) {
        ObjectNode normalized = mapper.createObjectNode();
        normalized.put("type", type);
        normalized.put("minNum", minNum);
        normalized.put("maxNum", maxNum);
        normalized.put("integerOnly", integerOnly);
        ArrayNode enumArr = normalized.putArray("enumOptions");
        enumOptions.forEach(enumArr::add);
        normalized.put("minDate", minDate);
        normalized.put("maxDate", maxDate);
        return normalized;
    }
}
