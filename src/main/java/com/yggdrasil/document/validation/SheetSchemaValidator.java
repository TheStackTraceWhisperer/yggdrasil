package com.yggdrasil.document.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.validation.normalizer.CellValueNormalizer;
import com.yggdrasil.document.validation.value.CellValueRules;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Server-side column schema validator matching index.html semantics (EC-12, EC-14, EC-16).
 */
@Component
public class SheetSchemaValidator {
    private final SchemaConfigValidator configValidator;

    public SheetSchemaValidator() {
        this(new SchemaConfigValidator());
    }

    public SheetSchemaValidator(SchemaConfigValidator configValidator) {
        this.configValidator = configValidator;
    }

    public ObjectNode validateAndNormalizeSchema(@Nullable JsonNode rawSchema, ObjectMapper mapper) {
        return configValidator.validateAndNormalizeSchema(rawSchema, mapper);
    }

    public String normalizeCellValue(@Nullable Object raw) {
        return CellValueNormalizer.normalize(raw);
    }

    public Optional<String> validateCellValue(@Nullable String rawValue, @Nullable JsonNode schema) {
        String type = (schema == null || !schema.isObject()) ? "freeform" : schema.path("type").asText("freeform");
        String raw = rawValue == null ? "" : rawValue.trim();
        if (schema == null || "freeform".equals(type) || raw.isEmpty()) {
            return Optional.empty();
        }
        return switch (type) {
            case "number" -> CellValueRules.validateNumber(raw, schema);
            case "enum" -> CellValueRules.validateEnum(raw, schema);
            case "date" -> CellValueRules.validateDate(raw, schema);
            case "boolean" -> CellValueRules.validateBoolean(raw);
            default -> Optional.empty();
        };
    }

    public List<ValidationWarning> validateSheetColumn(String sheetId, ObjectNode sheet, String colKey, JsonNode schema) {
        List<ValidationWarning> warnings = new ArrayList<>();
        if (!(sheet.get("nodes") instanceof ArrayNode nodes)) {
            return warnings;
        }
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String value = nodeObj.path(colKey).isNull() ? "" : nodeObj.path(colKey).asText("");
                validateCellValue(value, schema).ifPresent(reason ->
                        warnings.add(new ValidationWarning(sheetId, nodeObj.path("id").asText(""), colKey, value, reason)));
            }
        }
        return warnings;
    }

    public List<Map<String, String>> validateNodeAllColumns(ObjectNode sheet, ObjectNode node) {
        List<Map<String, String>> violations = new ArrayList<>();
        if (!(sheet.get("columnSchemas") instanceof ObjectNode schemasObj)
                || !(sheet.get("columns") instanceof ArrayNode colsArr)) {
            return violations;
        }
        for (JsonNode col : colsArr) {
            String key = col.path("key").asText("");
            JsonNode schema = key.isEmpty() ? null : schemasObj.get(key);
            if (schema == null) {
                continue;
            }
            String value = node.path(key).isNull() ? "" : node.path(key).asText("");
            validateCellValue(value, schema).ifPresent(reason -> {
                Map<String, String> v = new LinkedHashMap<>();
                v.put("colKey", key);
                v.put("value", value);
                v.put("reason", reason);
                violations.add(v);
            });
        }
        return violations;
    }
}
