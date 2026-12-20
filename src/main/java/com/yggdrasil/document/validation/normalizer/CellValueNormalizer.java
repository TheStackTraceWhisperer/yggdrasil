package com.yggdrasil.document.validation.normalizer;

import com.fasterxml.jackson.databind.JsonNode;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

/**
 * Normalizes MCP cell input values to canonical strings per EC-14.
 */
public final class CellValueNormalizer {
    private CellValueNormalizer() {}

    public static String normalize(@Nullable Object raw) {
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
            return normalizeFloating(n);
        }
        if (raw instanceof JsonNode jn) {
            return normalizeJsonNode(jn);
        }
        if (raw instanceof Map<?, ?> || raw instanceof Collection<?> || raw.getClass().isArray()) {
            throw nonScalarException(raw.getClass().getSimpleName());
        }
        return raw.toString();
    }

    private static String normalizeFloating(Number n) {
        if (!Double.isFinite(n.doubleValue())) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Cell value cannot be NaN or Infinite.",
                    Map.of(),
                    "Provide a finite number, boolean, string, or null."
            );
        }
        return n.toString();
    }

    private static String normalizeJsonNode(JsonNode jn) {
        if (jn.isNull() || jn.isMissingNode()) {
            return "";
        }
        if (jn.isContainerNode()) {
            throw nonScalarException(jn.getNodeType().name());
        }
        return jn.asText("");
    }

    private static DocServiceException nonScalarException(String valueType) {
        return new DocServiceException(
                ErrorCode.INVALID_ARGUMENT,
                "Cell value must be a scalar (string, number, boolean, or null); objects and arrays are not supported.",
                Map.of("valueType", valueType),
                "Pass a string, number, boolean, or null."
        );
    }
}
