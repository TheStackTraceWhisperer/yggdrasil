package com.yggdrasil.web.api;

import org.jspecify.annotations.Nullable;

/**
 * Request body for creating a new document via {@code POST /api/documents}.
 */
public record CreateDocumentRequest(
        @Nullable String docId,
        @Nullable String initialSheetName,
        @Nullable Boolean includeDefaultColumns
) {}
