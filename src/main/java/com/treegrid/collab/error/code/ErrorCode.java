package com.treegrid.collab.error.code;
/**
 * Canonical error codes defined by SPEC-MCP-001 (04-edge-cases-and-error-handling.md).
 */
public enum ErrorCode {
    DOC_NOT_FOUND(false),
    DOC_ALREADY_EXISTS(false),
    INVALID_DOC_ID(false),
    INVALID_ARGUMENT(false),
    SHEET_NOT_FOUND(false),
    LAST_SHEET_PROTECTED(false),
    NODE_NOT_FOUND(false),
    PARENT_NOT_FOUND(false),
    CYCLE_DETECTED(false),
    COLUMN_NOT_FOUND(false),
    PROTECTED_COLUMN(false),
    SCHEMA_VALIDATION_FAILED(false),
    REVISION_CONFLICT(true),
    PAYLOAD_TOO_LARGE(false),
    BATCH_FAILED(false),
    STORAGE_BUSY(true),
    ORIGIN_FORBIDDEN(false),
    UNAUTHORIZED(false);

    private final boolean defaultRetryable;

    ErrorCode(boolean defaultRetryable) {
        this.defaultRetryable = defaultRetryable;
    }

    public boolean isDefaultRetryable() {
        return defaultRetryable;
    }
}
