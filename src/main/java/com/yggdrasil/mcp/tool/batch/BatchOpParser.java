package com.yggdrasil.mcp.tool.batch;

import com.yggdrasil.document.model.batch.BatchOpInput;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses raw MCP {@code batch_mutate} operation maps into typed {@link BatchOpInput} records.
 */
public final class BatchOpParser {
    private BatchOpParser() {}

    public static @Nullable List<BatchOpInput> parse(@Nullable List<Map<String, Object>> operations) {
        if (operations == null) {
            return null;
        }
        List<BatchOpInput> parsed = new ArrayList<>(operations.size());
        for (int i = 0; i < operations.size(); i++) {
            Map<String, Object> raw = operations.get(i);
            if (raw == null) {
                throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Batch operation at index " + i + " cannot be null.");
            }
            Object toolObj = raw.get("tool");
            String tool = toolObj == null ? "" : String.valueOf(toolObj);
            parsed.add(new BatchOpInput(tool, parseArgs(raw.get("args"), i)));
        }
        return parsed;
    }

    private static Map<String, Object> parseArgs(@Nullable Object argsObj, int index) {
        if (argsObj == null) {
            return Map.of();
        }
        if (argsObj instanceof Map<?, ?> m) {
            Map<String, Object> args = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                args.put(String.valueOf(e.getKey()), e.getValue());
            }
            return args;
        }
        throw new DocServiceException(
                ErrorCode.INVALID_ARGUMENT,
                "Batch operation at index " + index + " has non-object 'args'.",
                Map.of("index", index),
                "Provide args as a JSON object."
        );
    }
}
