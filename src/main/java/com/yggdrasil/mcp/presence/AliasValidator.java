package com.yggdrasil.mcp.presence;

import com.yggdrasil.document.model.presence.AliasTextRules;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Validates and normalizes MCP session display aliases and audit actor strings
 * (SPEC-UI-VIS-001 D7, EC-VIS-17).
 */
public final class AliasValidator {
    public static final int MAX_ALIAS_LENGTH = AliasTextRules.MAX_ALIAS_LENGTH;

    private AliasValidator() {}

    public static @Nullable String validateAndNormalize(@Nullable String rawAlias) {
        if (rawAlias == null) {
            return null;
        }
        String trimmed = rawAlias.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        int length = trimmed.codePointCount(0, trimmed.length());
        if (length > MAX_ALIAS_LENGTH) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Alias length " + length + " exceeds maximum of " + MAX_ALIAS_LENGTH + " characters.",
                    Map.of("maxLength", MAX_ALIAS_LENGTH, "actualLength", length),
                    false,
                    "Provide a printable alias between 1 and " + MAX_ALIAS_LENGTH + " characters, or null/empty to reset."
            );
        }
        if (AliasTextRules.containsDisallowedCodePoint(trimmed)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Alias contains disallowed control or non-printable characters.",
                    Map.of("maxLength", MAX_ALIAS_LENGTH),
                    false,
                    "Remove control/format characters and provide 1-" + MAX_ALIAS_LENGTH + " printable characters."
            );
        }
        return trimmed;
    }

    public static String toMcpAuditActor(String displayName) {
        String normalized = displayName.trim().replaceAll("\\s+", "_");
        return "mcp:" + (normalized.isEmpty() ? "unknown" : normalized);
    }
}
