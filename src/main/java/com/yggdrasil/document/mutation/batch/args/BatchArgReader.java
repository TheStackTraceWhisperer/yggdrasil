package com.yggdrasil.document.mutation.batch.args;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Typed argument extractors and batch failure wrapper for {@code batch_mutate}.
 */
public final class BatchArgReader {
    private BatchArgReader() {}

    public static String reqString(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (v == null) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Missing required argument '" + key + "'.", Map.of("field", key), "Provide '" + key + "' in args.");
        }
        return String.valueOf(v);
    }

    public static @Nullable String optString(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public static @Nullable Object reqPresentValue(Map<String, Object> args, String key) {
        if (!args.containsKey(key)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Missing required argument '" + key + "'.",
                    Map.of("field", key),
                    "Provide '" + key + "' in args (null is allowed)."
            );
        }
        return args.get(key);
    }

    public static List<String> reqStringList(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (!(v instanceof List<?> list)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Argument '" + key + "' must be a JSON array of strings.",
                    Map.of("field", key),
                    "Provide '" + key + "' as an array of non-null strings."
            );
        }
        List<String> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            if (!(item instanceof String s)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Argument '" + key + "' element at index " + i + " must be a non-null string.",
                        Map.of("field", key, "index", i),
                        "Provide only non-null string elements in '" + key + "'."
                );
            }
            out.add(s);
        }
        return out;
    }

    public static boolean asBoolean(@Nullable Object v, String key, boolean defaultVal) {
        if (v == null) {
            return defaultVal;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Argument '" + key + "' must be a boolean.", Map.of("field", key), "Pass true or false for '" + key + "'.");
    }

    public static @Nullable Map<String, @Nullable Object> asCellsMap(@Nullable Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, @Nullable Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                out.put(String.valueOf(e.getKey()), e.getValue());
            }
            return out;
        }
        throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Argument 'cells' must be a JSON object map.", Map.of("field", "cells"), "Provide cells as an object mapping column keys to scalar values.");
    }

    public static @Nullable JsonNode toJsonNode(ObjectMapper mapper, @Nullable Object raw) {
        if (raw == null) {
            return null;
        }
        return raw instanceof JsonNode jn ? jn : mapper.valueToTree(raw);
    }

    public static DocServiceException wrapBatchFailure(String docId, int index, String tool, DocServiceException ex) {
        Map<String, Object> cause = new LinkedHashMap<>();
        cause.put("code", ex.getCode().name());
        cause.put("message", ex.getMessage());
        cause.put("details", ex.getDetails());
        cause.put("retryable", ex.isRetryable());
        if (ex.getSuggestion() != null) {
            cause.put("suggestion", ex.getSuggestion());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("docId", docId);
        details.put("failedIndex", index);
        details.put("failedTool", tool);
        details.put("cause", cause);
        return new DocServiceException(
                ErrorCode.BATCH_FAILED,
                "Batch failed at index " + index + " (" + tool + "): " + ex.getMessage() + " All changes were rolled back.",
                details,
                ex.isRetryable(),
                "Fix operation at index " + index + " and retry. Remember intra-batch cross-references to newly created IDs are not supported."
        );
    }
}
