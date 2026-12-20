package com.yggdrasil.document.validation;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * Non-blocking schema validation warning emitted for a cell write or schema audit.
 */
public record ValidationWarning(
        String sheetId,
        String nodeId,
        String colKey,
        String value,
        String reason,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer opIndex
) {
    public ValidationWarning(String sheetId, String nodeId, String colKey, String value, String reason) {
        this(sheetId, nodeId, colKey, value, reason, null);
    }

    public ValidationWarning withOpIndex(int idx) {
        return new ValidationWarning(sheetId, nodeId, colKey, value, reason, idx);
    }
}
