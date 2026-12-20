package com.yggdrasil.document.query.sheet.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Projection, validation, and indexing helpers for {@code get_sheet}.
 */
public final class SheetProjectionSupport {
    public record SheetIndex(Map<String, ObjectNode> byId, Map<String, List<ObjectNode>> childrenByParent) {}

    private SheetProjectionSupport() {}

    public static SheetIndex indexSheet(TreeHierarchyAnalyzer hierarchy, ArrayNode nodes) {
        Map<String, ObjectNode> byId = new LinkedHashMap<>();
        Map<String, List<ObjectNode>> childrenByParent = new HashMap<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                byId.put(nodeObj.path("id").asText(""), nodeObj);
                String parent = hierarchy.nullableParentId(nodeObj);
                childrenByParent.computeIfAbsent(parent == null ? "" : parent, k -> new ArrayList<>()).add(nodeObj);
            }
        }
        return new SheetIndex(byId, childrenByParent);
    }

    public static @Nullable Set<String> buildProjection(@Nullable List<String> columns, boolean treeMode) {
        if (columns == null || columns.isEmpty()) {
            return null;
        }
        Set<String> set = new LinkedHashSet<>();
        set.add("id");
        set.add("parentId");
        if (treeMode) {
            set.add("name");
        }
        for (String c : columns) {
            if (c != null && !c.isBlank()) {
                set.add(c.trim());
            }
        }
        return set;
    }

    public static ObjectNode projectNode(ObjectMapper mapper, ObjectNode source, @Nullable Set<String> projection) {
        if (projection == null) {
            return source.deepCopy();
        }
        ObjectNode out = mapper.createObjectNode();
        for (String key : projection) {
            JsonNode val = source.get(key);
            if (val != null) {
                out.set(key, val.deepCopy());
            }
        }
        return out;
    }

    public static String resolveFormat(@Nullable String format) {
        String resolved = (format == null || format.isBlank()) ? "tree" : format.trim().toLowerCase(Locale.ROOT);
        if (!"tree".equals(resolved) && !"flat".equals(resolved)) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Unsupported format '" + format + "'. Expected 'tree' or 'flat'.", Map.of("format", format == null ? "" : format), "Use format='tree' or format='flat'.");
        }
        return resolved;
    }

    public static void validateArgs(@Nullable Integer maxDepth, int limit, int offset, int maxLimit) {
        if (maxDepth != null && maxDepth < 0) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "maxDepth must be >= 0.", Map.of("maxDepth", maxDepth), "Pass a non-negative integer for maxDepth or omit it.");
        }
        if (limit < 1 || limit > maxLimit) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "limit must be between 1 and " + maxLimit + ".", Map.of("limit", limit), "Provide a limit between 1 and " + maxLimit + ".");
        }
        if (offset < 0) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "offset must be >= 0.", Map.of("offset", offset), "Provide a non-negative offset.");
        }
    }

    public static void ensureRootExists(String docId, String sheetId, @Nullable String rootNodeId, Map<String, ObjectNode> byId) {
        if (rootNodeId != null && !rootNodeId.isBlank() && !byId.containsKey(rootNodeId)) {
            throw new DocServiceException(ErrorCode.NODE_NOT_FOUND, "rootNodeId '" + rootNodeId + "' not found in sheet '" + sheetId + "'.", Map.of("docId", docId, "sheetId", sheetId, "rootNodeId", rootNodeId), "Provide an existing nodeId or omit rootNodeId.");
        }
    }
}
