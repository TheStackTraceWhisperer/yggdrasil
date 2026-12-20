package com.yggdrasil.document.query.search;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.query.search.match.NodeSearchMatcher;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.state.DocRoomCoordinator.CachedDoc;
import com.yggdrasil.document.validation.SheetSchemaValidator;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Server-side node search supporting substring query, exact column filters, subtrees, and schema violation audits.
 */
@Service
public class NodeSearchService {
    private static final Logger log = LoggerFactory.getLogger(NodeSearchService.class);
    public static final int MAX_SEARCH_LIMIT = 500;

    private final DocRoomCoordinator coordinator;
    private final DocRoomEngine engine;
    private final TreeHierarchyAnalyzer hierarchy;
    private final SheetSchemaValidator validator;

    public NodeSearchService(
            DocRoomCoordinator coordinator,
            DocRoomEngine engine,
            TreeHierarchyAnalyzer hierarchy,
            SheetSchemaValidator validator
    ) {
        this.coordinator = coordinator;
        this.engine = engine;
        this.hierarchy = hierarchy;
        this.validator = validator;
    }

    public ServiceResult searchNodes(
            String docId,
            String sheetId,
            @Nullable String query,
            @Nullable Map<String, @Nullable String> filters,
            @Nullable String parentId,
            boolean includeAncestors,
            boolean onlyInvalid,
            int limit
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        validateLimit(limit);

        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = coordinator.getOrLoadDocRequired(docId);
            ObjectNode sheet = coordinator.requireSheet(doc.state(), docId, sheetId);
            ArrayNode nodes = engine.ensureArray(sheet, "nodes");
            Map<String, ObjectNode> byId = NodeSearchMatcher.indexNodes(nodes);
            NodeSearchMatcher.validateFilterColumns(engine, docId, sheetId, sheet, filters);
            @Nullable Set<String> subtreeFilter = resolveSubtreeFilter(docId, sheetId, nodes, byId, parentId);

            String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            Set<String> matchedIds = new LinkedHashSet<>();
            Map<String, List<Map<String, String>>> violationsById = new HashMap<>();
            collectMatches(sheet, byId, subtreeFilter, q, filters, onlyInvalid, matchedIds, violationsById);

            Set<String> selectedMatches = takeFirst(matchedIds, limit);
            Set<String> included = expandAncestors(nodes, byId, selectedMatches, includeAncestors);
            List<Map<String, Object>> results = buildResults(byId, included, selectedMatches, violationsById);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("sheetId", sheetId);
            data.put("totalMatched", matchedIds.size());
            data.put("returnedMatches", selectedMatches.size());
            data.put("returnedTotal", results.size());
            data.put("truncated", matchedIds.size() > limit);
            data.put("results", results);
            log.info("op=search_nodes docId={} sheetId={} matched={} returned={} durationMs={}",
                    docId, sheetId, matchedIds.size(), results.size(), System.currentTimeMillis() - start);
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    private void collectMatches(
            ObjectNode sheet,
            Map<String, ObjectNode> byId,
            @Nullable Set<String> subtreeFilter,
            String q,
            @Nullable Map<String, @Nullable String> filters,
            boolean onlyInvalid,
            Set<String> matchedIds,
            Map<String, List<Map<String, String>>> violationsById
    ) {
        for (ObjectNode nodeObj : byId.values()) {
            String id = nodeObj.path("id").asText("");
            if (!passesPredicates(nodeObj, id, subtreeFilter, q, filters)) {
                continue;
            }
            List<Map<String, String>> violations = validator.validateNodeAllColumns(sheet, nodeObj);
            if (onlyInvalid && violations.isEmpty()) {
                continue;
            }
            matchedIds.add(id);
            if (!violations.isEmpty()) {
                violationsById.put(id, violations);
            }
        }
    }

    private boolean passesPredicates(
            ObjectNode nodeObj,
            String id,
            @Nullable Set<String> subtreeFilter,
            String q,
            @Nullable Map<String, @Nullable String> filters
    ) {
        if (subtreeFilter != null && !subtreeFilter.contains(id)) {
            return false;
        }
        if (!q.isEmpty() && !NodeSearchMatcher.matchesQuery(nodeObj, q)) {
            return false;
        }
        return filters == null || filters.isEmpty() || NodeSearchMatcher.matchesFilters(nodeObj, filters);
    }

    private Set<String> expandAncestors(
            ArrayNode nodes,
            Map<String, ObjectNode> byId,
            Set<String> selectedMatches,
            boolean includeAncestors
    ) {
        Set<String> included = new LinkedHashSet<>(selectedMatches);
        if (!includeAncestors) {
            return included;
        }
        Map<String, @Nullable String> parentMap = hierarchy.buildParentMap(nodes);
        for (String matchId : selectedMatches) {
            String cursor = parentMap.get(matchId);
            Set<String> guard = new HashSet<>();
            while (cursor != null && !cursor.isEmpty() && byId.containsKey(cursor) && guard.add(cursor)) {
                included.add(cursor);
                cursor = parentMap.get(cursor);
            }
        }
        return included;
    }

    private List<Map<String, Object>> buildResults(
            Map<String, ObjectNode> byId,
            Set<String> included,
            Set<String> selectedMatches,
            Map<String, List<Map<String, String>>> violationsById
    ) {
        List<Map<String, Object>> results = new ArrayList<>();
        for (ObjectNode nodeObj : byId.values()) {
            String id = nodeObj.path("id").asText("");
            if (!included.contains(id)) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("node", nodeObj.deepCopy());
            item.put("matched", selectedMatches.contains(id));
            List<Map<String, String>> v = violationsById.get(id);
            if (v != null && !v.isEmpty()) {
                item.put("violations", v);
            }
            results.add(item);
        }
        return results;
    }

    private @Nullable Set<String> resolveSubtreeFilter(
            String docId,
            String sheetId,
            ArrayNode nodes,
            Map<String, ObjectNode> byId,
            @Nullable String parentId
    ) {
        if (parentId == null || parentId.isBlank()) {
            return null;
        }
        if (!byId.containsKey(parentId)) {
            throw new DocServiceException(
                    ErrorCode.PARENT_NOT_FOUND,
                    "parentId '" + parentId + "' not found in sheet '" + sheetId + "'.",
                    Map.of("docId", docId, "sheetId", sheetId, "parentId", parentId),
                    "Provide an existing nodeId or omit parentId."
            );
        }
        Set<String> subtree = new HashSet<>(hierarchy.collectDescendants(nodes, parentId));
        subtree.remove(parentId);
        return subtree;
    }

    private Set<String> takeFirst(Set<String> ids, int limit) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : ids) {
            if (out.size() >= limit) {
                break;
            }
            out.add(id);
        }
        return out;
    }

    private void validateLimit(int limit) {
        if (limit < 1 || limit > MAX_SEARCH_LIMIT) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "limit must be between 1 and " + MAX_SEARCH_LIMIT + ".",
                    Map.of("limit", limit),
                    "Provide a limit between 1 and " + MAX_SEARCH_LIMIT + "."
            );
        }
    }
}
