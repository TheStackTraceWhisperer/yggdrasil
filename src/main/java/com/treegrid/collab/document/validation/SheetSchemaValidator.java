package com.treegrid.collab.document.validation;

import com.treegrid.collab.error.code.ErrorCode;
import com.treegrid.collab.error.exception.DocServiceException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Server-side column schema validator and cell value normalizer matching index.html semantics (EC-12, EC-14, EC-16).
 */
@Component
public class SheetSchemaValidator {
    private static final Pattern NUMBER_PATTERN = Pattern.compile("^[-+]?(\\d+\\.?\\d*|\\.\\d+)$");
    private static final Pattern DATE_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Set<String> VALID_TYPES = Set.of("freeform", "number", "enum", "date", "boolean");
    private static final Set<String> BOOLEAN_VALUES = Set.of("true", "false", "yes", "no", "1", "0");

    public record ValidationWarning(
            String sheetId,
            String nodeId,
            String colKey,
            String value,
            String reason,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer opIndex
    ) {
        public ValidationWarning(String sheetId, String nodeId, String colKey, String value, String reason) {
            this(sheetId, nodeId, colKey, value, reason, null);
        }

        public ValidationWarning withOpIndex(int idx) {
            return new ValidationWarning(sheetId, nodeId, colKey, value, reason, idx);
        }
    }

    /**
     * Validates a single cell string against its column schema.
     * Empty/whitespace-only values are always valid (matching index.html).
     */
    public Optional<String> validateCellValue(String rawValue, JsonNode schema) {
        if (schema == null || schema.isNull() || !schema.isObject()) {
            return Optional.empty();
        }
        String type = schema.path("type").asText("freeform");
        if ("freeform".equals(type)) {
            return Optional.empty();
        }

        String raw = rawValue == null ? "" : rawValue.trim();
        if (raw.isEmpty()) {
            return Optional.empty();
        }

        return switch (type) {
            case "number" -> validateNumber(raw, schema);
            case "enum" -> validateEnum(raw, schema);
            case "date" -> validateDate(raw, schema);
            case "boolean" -> validateBoolean(raw);
            default -> Optional.empty();
        };
    }

    private Optional<String> validateNumber(String raw, JsonNode schema) {
        if (!NUMBER_PATTERN.matcher(raw).matches()) {
            return Optional.of("\"" + raw + "\" is not a valid number");
        }
        double num;
        try {
            num = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return Optional.of("\"" + raw + "\" is not a valid number");
        }
        if (!Double.isFinite(num)) {
            return Optional.of("\"" + raw + "\" is not a valid number");
        }
        if (schema.path("integerOnly").asBoolean(false) && Math.rint(num) != num) {
            return Optional.of(raw + " must be an integer");
        }
        String minStr = textField(schema, "minNum");
        if (!minStr.isEmpty()) {
            double min = Double.parseDouble(minStr);
            if (num < min) {
                return Optional.of("Value " + raw + " is below min " + minStr);
            }
        }
        String maxStr = textField(schema, "maxNum");
        if (!maxStr.isEmpty()) {
            double max = Double.parseDouble(maxStr);
            if (num > max) {
                return Optional.of("Value " + raw + " exceeds max " + maxStr);
            }
        }
        return Optional.empty();
    }

    private Optional<String> validateEnum(String raw, JsonNode schema) {
        JsonNode options = schema.get("enumOptions");
        if (options == null || !options.isArray() || options.isEmpty()) {
            return Optional.empty();
        }
        List<String> allowed = new ArrayList<>();
        boolean matched = false;
        for (JsonNode opt : options) {
            String optText = opt.asText("");
            allowed.add(optText);
            if (optText.equals(raw)) {
                matched = true;
            }
        }
        if (!matched) {
            return Optional.of("\"" + raw + "\" is not in allowed options (" + String.join(", ", allowed) + ")");
        }
        return Optional.empty();
    }

    private Optional<String> validateDate(String raw, JsonNode schema) {
        LocalDate date = parseStrictIsoDate(raw);
        if (date == null) {
            return Optional.of("\"" + raw + "\" is not a valid YYYY-MM-DD date");
        }
        String minDateStr = textField(schema, "minDate");
        if (!minDateStr.isEmpty()) {
            LocalDate minDate = parseStrictIsoDate(minDateStr);
            if (minDate != null && date.isBefore(minDate)) {
                return Optional.of("Date " + raw + " is before min " + minDateStr);
            }
        }
        String maxDateStr = textField(schema, "maxDate");
        if (!maxDateStr.isEmpty()) {
            LocalDate maxDate = parseStrictIsoDate(maxDateStr);
            if (maxDate != null && date.isAfter(maxDate)) {
                return Optional.of("Date " + raw + " is after max " + maxDateStr);
            }
        }
        return Optional.empty();
    }

    private Optional<String> validateBoolean(String raw) {
        if (!BOOLEAN_VALUES.contains(raw.toLowerCase(Locale.ROOT))) {
            return Optional.of("\"" + raw + "\" is not a boolean (true/false)");
        }
        return Optional.empty();
    }

    /**
     * Validates and normalizes a column schema definition (EC-16).
     */
    public ObjectNode validateAndNormalizeSchema(JsonNode rawSchema, ObjectMapper mapper) {
        if (!(rawSchema instanceof ObjectNode schemaObj)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Schema must be a JSON object.",
                    Map.of(),
                    "Provide an object with a 'type' field: freeform, number, enum, date, or boolean."
            );
        }

        String type = schemaObj.path("type").asText("").trim().toLowerCase(Locale.ROOT);
        if (!VALID_TYPES.contains(type)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Unknown schema type '" + type + "'.",
                    Map.of("type", type, "allowedTypes", VALID_TYPES),
                    "Use one of: freeform, number, enum, date, boolean."
            );
        }

        String minNum = "";
        String maxNum = "";
        boolean integerOnly = schemaObj.path("integerOnly").asBoolean(false);
        List<String> enumOptions = List.of();
        String minDate = "";
        String maxDate = "";

        if ("number".equals(type)) {
            minNum = textField(schemaObj, "minNum");
            maxNum = textField(schemaObj, "maxNum");
            Double minVal = null;
            Double maxVal = null;
            if (!minNum.isEmpty()) {
                minVal = parseBoundNumber(minNum, "minNum");
            }
            if (!maxNum.isEmpty()) {
                maxVal = parseBoundNumber(maxNum, "maxNum");
            }
            if (minVal != null && maxVal != null && minVal > maxVal) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Schema minNum (" + minNum + ") cannot exceed maxNum (" + maxNum + ").",
                        Map.of("minNum", minNum, "maxNum", maxNum),
                        "Ensure minNum <= maxNum."
                );
            }
        } else if ("date".equals(type)) {
            minDate = textField(schemaObj, "minDate");
            maxDate = textField(schemaObj, "maxDate");
            LocalDate minVal = null;
            LocalDate maxVal = null;
            if (!minDate.isEmpty()) {
                minVal = parseStrictIsoDate(minDate);
                if (minVal == null) {
                    throw new DocServiceException(
                            ErrorCode.INVALID_ARGUMENT,
                            "Invalid minDate '" + minDate + "'. Expected valid YYYY-MM-DD.",
                            Map.of("minDate", minDate),
                            "Use a valid calendar date formatted as YYYY-MM-DD."
                    );
                }
            }
            if (!maxDate.isEmpty()) {
                maxVal = parseStrictIsoDate(maxDate);
                if (maxVal == null) {
                    throw new DocServiceException(
                            ErrorCode.INVALID_ARGUMENT,
                            "Invalid maxDate '" + maxDate + "'. Expected valid YYYY-MM-DD.",
                            Map.of("maxDate", maxDate),
                            "Use a valid calendar date formatted as YYYY-MM-DD."
                    );
                }
            }
            if (minVal != null && maxVal != null && minVal.isAfter(maxVal)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Schema minDate (" + minDate + ") cannot be after maxDate (" + maxDate + ").",
                        Map.of("minDate", minDate, "maxDate", maxDate),
                        "Ensure minDate <= maxDate."
                );
            }
        } else if ("enum".equals(type)) {
            JsonNode optsNode = schemaObj.get("enumOptions");
            if (!(optsNode instanceof ArrayNode optsArr)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Enum schema requires a non-empty 'enumOptions' array.",
                        Map.of("type", type),
                        "Provide enumOptions with at least one non-blank string."
                );
            }
            LinkedHashSet<String> dedup = new LinkedHashSet<>();
            for (JsonNode item : optsArr) {
                if (item == null || item.isNull() || item.isObject() || item.isArray()) {
                    throw new DocServiceException(
                            ErrorCode.INVALID_ARGUMENT,
                            "enumOptions entries must be scalar strings.",
                            Map.of("type", type),
                            "Provide non-blank string values in enumOptions."
                    );
                }
                String trimmed = item.asText("").trim();
                if (!trimmed.isEmpty()) {
                    dedup.add(trimmed);
                }
            }
            if (dedup.isEmpty()) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Enum schema 'enumOptions' must contain at least one non-blank option after trimming.",
                        Map.of("type", type),
                        "Provide at least one non-blank string in enumOptions."
                );
            }
            enumOptions = new ArrayList<>(dedup);
        }

        ObjectNode normalized = mapper.createObjectNode();
        normalized.put("type", type);
        normalized.put("minNum", minNum);
        normalized.put("maxNum", maxNum);
        normalized.put("integerOnly", "number".equals(type) && integerOnly);
        ArrayNode enumArr = normalized.putArray("enumOptions");
        for (String opt : enumOptions) {
            enumArr.add(opt);
        }
        normalized.put("minDate", minDate);
        normalized.put("maxDate", maxDate);
        return normalized;
    }

    /**
     * Normalizes MCP cell input values per EC-14.
     * null -> ""; scalars -> canonical string; objects/arrays -> INVALID_ARGUMENT.
     */
    public String normalizeCellValue(Object raw) {
        if (raw == null) {
            return "";
        }
        if (raw instanceof String s) {
            return s;
        }
        if (raw instanceof Boolean b) {
            return b ? "true" : "false";
        }
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            return raw.toString();
        }
        if (raw instanceof BigDecimal bd) {
            return bd.stripTrailingZeros().toPlainString();
        }
        if (raw instanceof Number n) {
            double d = n.doubleValue();
            if (!Double.isFinite(d)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Cell value cannot be NaN or Infinite.",
                        Map.of(),
                        "Provide a finite number, boolean, string, or null."
                );
            }
            return raw.toString();
        }
        if (raw instanceof JsonNode jn) {
            if (jn.isNull() || jn.isMissingNode()) {
                return "";
            }
            if (jn.isContainerNode()) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Cell value must be a scalar (string, number, boolean, or null); objects and arrays are not supported.",
                        Map.of("valueType", jn.getNodeType().name()),
                        "Pass a string, number, boolean, or null."
                );
            }
            return jn.asText("");
        }
        if (raw instanceof Map<?, ?> || raw instanceof Collection<?> || raw.getClass().isArray()) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Cell value must be a scalar (string, number, boolean, or null); objects and arrays are not supported.",
                    Map.of("valueType", raw.getClass().getSimpleName()),
                    "Pass a string, number, boolean, or null."
            );
        }
        return raw.toString();
    }

    /**
     * Audits every existing row in a sheet against a newly applied column schema.
     */
    public List<ValidationWarning> validateSheetColumn(String sheetId, ObjectNode sheet, String colKey, JsonNode schema) {
        List<ValidationWarning> warnings = new ArrayList<>();
        JsonNode nodesNode = sheet.get("nodes");
        if (!(nodesNode instanceof ArrayNode nodes)) {
            return warnings;
        }
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String value = nodeObj.path(colKey).isNull() ? "" : nodeObj.path(colKey).asText("");
                Optional<String> violation = validateCellValue(value, schema);
                violation.ifPresent(reason -> warnings.add(new ValidationWarning(
                        sheetId,
                        nodeObj.path("id").asText(""),
                        colKey,
                        value,
                        reason
                )));
            }
        }
        return warnings;
    }

    /**
     * Validates all defined columns of a node, returning violation maps for search_nodes(onlyInvalid=true).
     */
    public List<Map<String, String>> validateNodeAllColumns(ObjectNode sheet, ObjectNode node) {
        List<Map<String, String>> violations = new ArrayList<>();
        JsonNode schemas = sheet.get("columnSchemas");
        if (!(schemas instanceof ObjectNode schemasObj)) {
            return violations;
        }
        JsonNode cols = sheet.get("columns");
        if (!(cols instanceof ArrayNode colsArr)) {
            return violations;
        }
        for (JsonNode col : colsArr) {
            String key = col.path("key").asText("");
            if (key.isEmpty()) {
                continue;
            }
            JsonNode schema = schemasObj.get(key);
            if (schema == null) {
                continue;
            }
            String value = node.path(key).isNull() ? "" : node.path(key).asText("");
            Optional<String> err = validateCellValue(value, schema);
            if (err.isPresent()) {
                Map<String, String> v = new LinkedHashMap<>();
                v.put("colKey", key);
                v.put("value", value);
                v.put("reason", err.get());
                violations.add(v);
            }
        }
        return violations;
    }

    private double parseBoundNumber(String raw, String fieldName) {
        if (!NUMBER_PATTERN.matcher(raw).matches()) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Invalid " + fieldName + " value '" + raw + "'.",
                    Map.of(fieldName, raw),
                    "Provide a valid numeric string or empty string."
            );
        }
        try {
            double v = Double.parseDouble(raw);
            if (!Double.isFinite(v)) {
                throw new NumberFormatException("non-finite");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Invalid " + fieldName + " value '" + raw + "'.",
                    Map.of(fieldName, raw),
                    "Provide a finite numeric value."
            );
        }
    }

    private LocalDate parseStrictIsoDate(String raw) {
        if (!DATE_PATTERN.matcher(raw).matches()) {
            return null;
        }
        try {
            return LocalDate.parse(raw);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private String textField(JsonNode obj, String field) {
        JsonNode val = obj.get(field);
        if (val == null || val.isNull()) {
            return "";
        }
        return val.asText("").trim();
    }
}
