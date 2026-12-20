package com.yggdrasil.document.model.result;

import com.yggdrasil.document.validation.ValidationWarning;

import java.util.List;
import java.util.Map;

/**
 * Standard service result returned to MCP tool handlers.
 */
public record ServiceResult(
        String docId,
        long revision,
        Map<String, Object> data,
        List<ValidationWarning> warnings
) {}
