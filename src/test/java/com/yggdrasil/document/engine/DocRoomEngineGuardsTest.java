package com.yggdrasil.document.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocRoomEngineGuardsTest {
    private final DocRoomEngine engine = new DocRoomEngine();
    private final TreeHierarchyAnalyzer hierarchy = new TreeHierarchyAnalyzer();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validateDocIdAllowsSafeNamesAndRejectsTraversalOrInvalidChars() {
        engine.validateDocId("default");
        engine.validateDocId("q2-launch_2026.v1");
        engine.validateDocId("a".repeat(128));

        for (String bad : new String[]{"", " ", "../etc/passwd", "a/b", ".hidden", "-bad", "a".repeat(129), "has space"}) {
            assertThatThrownBy(() -> engine.validateDocId(bad))
                    .isInstanceOf(DocServiceException.class)
                    .extracting(e -> ((DocServiceException) e).getCode())
                    .isEqualTo(ErrorCode.INVALID_DOC_ID);
        }
    }

    @Test
    void wouldCreateCycleDetectsSelfMultiHopAndTerminatesOnCorruptCycle() throws Exception {
        ObjectNode doc = (ObjectNode) mapper.readTree("""
                {
                  "sheets": [{
                    "id": "s1",
                    "nodes": [
                      { "id": "A", "parentId": null },
                      { "id": "B", "parentId": "A" },
                      { "id": "C", "parentId": "B" },
                      { "id": "X", "parentId": "Y" },
                      { "id": "Y", "parentId": "X" }
                    ]
                  }]
                }
                """);
        ArrayNode nodes = (ArrayNode) doc.path("sheets").get(0).path("nodes");

        assertThat(hierarchy.wouldCreateCycle(nodes, "A", "A")).isTrue();
        assertThat(hierarchy.wouldCreateCycle(nodes, "A", "C")).isTrue();
        assertThat(hierarchy.wouldCreateCycle(nodes, "A", "B")).isTrue();
        assertThat(hierarchy.wouldCreateCycle(nodes, "C", null)).isFalse();
        assertThat(hierarchy.wouldCreateCycle(nodes, "C", "X")).isFalse();
    }

    @Test
    void collectDescendantsReturnsFullSubtree() throws Exception {
        ObjectNode doc = (ObjectNode) mapper.readTree("""
                {
                  "sheets": [{
                    "id": "s1",
                    "nodes": [
                      { "id": "1", "parentId": null },
                      { "id": "2", "parentId": "1" },
                      { "id": "3", "parentId": "2" },
                      { "id": "4", "parentId": "1" },
                      { "id": "5", "parentId": null }
                    ]
                  }]
                }
                """);
        ArrayNode nodes = (ArrayNode) doc.path("sheets").get(0).path("nodes");
        assertThat(hierarchy.collectDescendants(nodes, "1")).containsExactlyInAnyOrder("1", "2", "3", "4");
        assertThat(hierarchy.collectDescendants(nodes, "2")).containsExactlyInAnyOrder("2", "3");
        assertThat(hierarchy.collectDescendants(nodes, "5")).containsExactly("5");
    }

    @Test
    void stripsColumnHiddenAcrossSanitizeAddSheetAndSyncColumns() throws Exception {
        ObjectNode raw = (ObjectNode) mapper.readTree("""
                {
                  "sheets": [{
                    "id": "s1",
                    "name": "One",
                    "columns": [
                      { "key": "name", "label": "Item", "hidden": true },
                      { "key": "status", "label": "Status", "hidden": true }
                    ],
                    "nodes": [{ "id": "1", "parentId": null, "name": "Root", "expanded": true }]
                  }]
                }
                """);
        ObjectNode sanitized = engine.sanitizeFullState(raw, mapper);
        assertThat(sanitized.path("sheets").get(0).path("columns").get(0).has("hidden")).isFalse();
        assertThat(sanitized.path("sheets").get(0).path("columns").get(1).has("hidden")).isFalse();
        assertThat(sanitized.path("sheets").get(0).path("nodes").get(0).has("expanded")).isFalse();

        ObjectNode syncMsg = (ObjectNode) mapper.readTree("""
                {
                  "op": "SYNC_COLUMNS",
                  "sheetId": "s1",
                  "columns": [{ "key": "name", "label": "Item", "hidden": true }]
                }
                """);
        assertThat(engine.applyOperation(sanitized, syncMsg)).isTrue();
        assertThat(sanitized.path("sheets").get(0).path("columns").get(0).has("hidden")).isFalse();

        ObjectNode addSheetMsg = (ObjectNode) mapper.readTree("""
                {
                  "op": "ADD_SHEET",
                  "sheet": {
                    "id": "s2",
                    "name": "Two",
                    "columns": [{ "key": "name", "label": "Item", "hidden": true }],
                    "nodes": []
                  }
                }
                """);
        assertThat(engine.applyOperation(sanitized, addSheetMsg)).isTrue();
        assertThat(sanitized.path("sheets").get(1).path("columns").get(0).has("hidden")).isFalse();
    }
}
