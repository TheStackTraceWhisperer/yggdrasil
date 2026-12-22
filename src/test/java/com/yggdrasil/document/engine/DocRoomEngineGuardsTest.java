package com.yggdrasil.document.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.op.LayoutBounds;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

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

    @Test
    void layoutBoundsSanitizeAndValidateWidthsAndRowHeights() {
        assertThat(LayoutBounds.clampColWidthPx(10)).isEqualTo(60);
        assertThat(LayoutBounds.clampColWidthPx(1500)).isEqualTo(800);
        assertThat(LayoutBounds.clampRowHeightPx(10)).isEqualTo(24);
        assertThat(LayoutBounds.clampRowHeightPx(1000)).isEqualTo(400);

        assertThat(LayoutBounds.sanitizeWsColumnWidth("34%")).isEqualTo("34%");
        assertThat(LayoutBounds.sanitizeWsColumnWidth("0%")).isEqualTo("150px");
        assertThat(LayoutBounds.sanitizeWsColumnWidth("150%")).isEqualTo("150px");
        assertThat(LayoutBounds.sanitizeWsColumnWidth("-50px")).isEqualTo("60px");
        assertThat(LayoutBounds.sanitizeWsColumnWidth("50000px")).isEqualTo("800px");
        assertThat(LayoutBounds.sanitizeWsColumnWidth("999999999999999px")).isEqualTo("150px");
        assertThat(LayoutBounds.sanitizeWsColumnWidth("auto; bad")).isEqualTo("150px");
        assertThat(LayoutBounds.sanitizeWsColumnWidth("NaN")).isEqualTo("150px");
        assertThat(LayoutBounds.sanitizeWsColumnWidth(null)).isEqualTo("150px");

        assertThat(LayoutBounds.validateMcpColumnWidth("60px")).isEqualTo("60px");
        assertThat(LayoutBounds.validateMcpColumnWidth("800px")).isEqualTo("800px");
        assertThat(LayoutBounds.validateMcpColumnWidth("25%")).isEqualTo("25%");
        for (String bad : new String[]{"", "   ", "59px", "801px", "0%", "101%", "150.5px", "auto; bad", "999999999999px", null}) {
            assertThatThrownBy(() -> LayoutBounds.validateMcpColumnWidth(bad))
                    .isInstanceOf(DocServiceException.class)
                    .extracting(e -> ((DocServiceException) e).getCode())
                    .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        }

        assertThat(LayoutBounds.validateMcpRowHeight(null)).isNull();
        assertThat(LayoutBounds.validateMcpRowHeight((byte) 24)).isEqualTo(24);
        assertThat(LayoutBounds.validateMcpRowHeight((short) 48)).isEqualTo(48);
        assertThat(LayoutBounds.validateMcpRowHeight(120)).isEqualTo(120);
        assertThat(LayoutBounds.validateMcpRowHeight(400L)).isEqualTo(400);
        assertThat(LayoutBounds.validateMcpRowHeight(BigInteger.valueOf(72))).isEqualTo(72);
        for (Object bad : new Object[]{23, 401, BigInteger.valueOf(999), 48.5, 48.0f, "48", true}) {
            assertThatThrownBy(() -> LayoutBounds.validateMcpRowHeight(bad))
                    .isInstanceOf(DocServiceException.class)
                    .extracting(e -> ((DocServiceException) e).getCode())
                    .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        }
    }

    @Test
    void sanitizeFullStateAndSyncColumnsSanitizeWidthsAndRowHeights() throws Exception {
        ObjectNode raw = (ObjectNode) mapper.readTree("""
                {
                  "sheets": [{
                    "id": "s1",
                    "name": "One",
                    "columns": [
                      { "key": "name", "label": "Item", "width": "auto; bad", "hidden": true },
                      { "key": "status", "label": "Status", "width": "-20px" },
                      { "key": "notes", "label": "Notes", "width": "27%" },
                      { "key": "plain", "label": "Plain" }
                    ],
                    "nodes": [
                      { "id": "n1", "parentId": null, "name": "Root" }
                    ],
                    "rowHeights": {
                      "n1": 900,
                      "orphan": 120,
                      "n2": "bad"
                    }
                  }]
                }
                """);
        ObjectNode sanitized = engine.sanitizeFullState(raw, mapper);
        ObjectNode sheet = (ObjectNode) sanitized.path("sheets").get(0);
        assertThat(sheet.path("columns").get(0).path("width").asText()).isEqualTo("150px");
        assertThat(sheet.path("columns").get(0).has("hidden")).isFalse();
        assertThat(sheet.path("columns").get(1).path("width").asText()).isEqualTo("60px");
        assertThat(sheet.path("columns").get(2).path("width").asText()).isEqualTo("27%");
        assertThat(sheet.path("columns").get(3).has("width")).isFalse();
        assertThat(sheet.path("rowHeights").size()).isEqualTo(1);
        assertThat(sheet.path("rowHeights").path("n1").asInt()).isEqualTo(400);

        // Non-object rowHeights removed cleanly
        ObjectNode nonObjRh = sheet.deepCopy();
        nonObjRh.put("rowHeights", "bad");
        assertThat(engine.sanitizeSheet(nonObjRh).has("rowHeights")).isFalse();

        // SYNC_COLUMNS sanitizes widths on apply and sanitizeOperationPayload
        ObjectNode syncMsg = (ObjectNode) mapper.readTree("""
                {
                  "op": "SYNC_COLUMNS",
                  "sheetId": "s1",
                  "columns": [{ "key": "name", "label": "Item", "width": "50000px", "hidden": true }]
                }
                """);
        ObjectNode cleanPayload = engine.sanitizeOperationPayload(syncMsg, mapper);
        assertThat(cleanPayload.path("columns").get(0).path("width").asText()).isEqualTo("800px");
        assertThat(cleanPayload.path("columns").get(0).has("hidden")).isFalse();
        assertThat(engine.applyOperation(sanitized, syncMsg)).isTrue();
        assertThat(sanitized.path("sheets").get(0).path("columns").get(0).path("width").asText()).isEqualTo("800px");
    }
}
