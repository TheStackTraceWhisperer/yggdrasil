package com.yggdrasil.document.engine;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DocRoomEngineTest {

    private final DocRoomEngine engine = new DocRoomEngine();
    private final ObjectMapper mapper = new ObjectMapper();

    private ObjectNode sampleDoc() throws Exception {
        return (ObjectNode) mapper.readTree("""
                {
                  "sheets": [
                    {
                      "id": "sheet-1",
                      "name": "Sheet 1",
                      "columns": [
                        { "key": "name", "label": "Item (Tree)", "width": "40%", "hidden": false },
                        { "key": "status", "label": "Status", "width": "30%", "hidden": false }
                      ],
                      "columnSchemas": {
                        "status": { "type": "enum", "enumOptions": ["Active", "Draft"] }
                      },
                      "nodes": [
                        { "id": "1", "parentId": null, "name": "Root", "status": "Active" },
                        { "id": "2", "parentId": "1", "name": "Child A", "status": "Draft" },
                        { "id": "3", "parentId": "1", "name": "Child B", "status": "Draft" }
                      ]
                    }
                  ]
                }
                """);
    }

    @Test
    void sanitizeFullStateStripsExpandedAndHandlesEdgeInputs() throws Exception {
        ObjectNode raw = (ObjectNode) mapper.readTree("""
                {
                  "sheets": [
                    {
                      "id": "s1",
                      "name": "One",
                      "nodes": [
                        { "id": "n1", "parentId": null, "name": "A", "expanded": true },
                        "non-object-node"
                      ]
                    },
                    "non-object-sheet"
                  ]
                }
                """);

        ObjectNode sanitized = engine.sanitizeFullState(raw, mapper);
        assertThat(sanitized.path("sheets")).hasSize(1);
        JsonNode node = sanitized.path("sheets").get(0).path("nodes").get(0);
        assertThat(node.has("expanded")).isFalse();
        assertThat(node.path("name").asText()).isEqualTo("A");

        assertThat(engine.sanitizeFullState(null, mapper).path("sheets")).isEmpty();
        assertThat(engine.sanitizeFullState(mapper.createObjectNode(), mapper).path("sheets")).isEmpty();
    }

    @Test
    void applyOperationReturnsFalseForUnknownOp() throws Exception {
        ObjectNode doc = sampleDoc();
        ObjectNode msg = mapper.createObjectNode().put("op", "DOES_NOT_EXIST");
        assertThat(engine.applyOperation(doc, msg)).isFalse();
    }

    @Test
    void setCellUpdatesExistingNodeAndRejectsInvalidInputs() throws Exception {
        ObjectNode doc = sampleDoc();
        ObjectNode valid = mapper.createObjectNode()
                .put("op", "SET_CELL")
                .put("sheetId", "sheet-1")
                .put("nodeId", "2")
                .put("col", "status")
                .put("value", "Active");
        assertThat(engine.applyOperation(doc, valid)).isTrue();
        assertThat(doc.path("sheets").get(0).path("nodes").get(1).path("status").asText()).isEqualTo("Active");

        assertThat(engine.applyOperation(doc, valid.deepCopy().put("sheetId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, valid.deepCopy().put("nodeId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, valid.deepCopy().put("col", ""))).isFalse();
        assertThat(engine.applyOperation(doc, valid.deepCopy().put("sheetId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, valid.deepCopy().put("nodeId", "999"))).isFalse();
    }

    @Test
    void insertNodeHandlesPlacementStrippingAndValidation() throws Exception {
        ObjectNode doc = sampleDoc();

        ObjectNode insertAfter = mapper.createObjectNode()
                .put("op", "INSERT_NODE")
                .put("sheetId", "sheet-1")
                .put("afterNodeId", "2");
        insertAfter.putObject("node")
                .put("id", "4")
                .put("parentId", "1")
                .put("name", "Inserted After 2")
                .put("expanded", true);

        assertThat(engine.applyOperation(doc, insertAfter)).isTrue();
        ArrayNode nodes = (ArrayNode) doc.path("sheets").get(0).path("nodes");
        assertThat(nodes).hasSize(4);
        assertThat(nodes.get(2).path("id").asText()).isEqualTo("4");
        assertThat(nodes.get(2).has("expanded")).isFalse();

        // Append when afterNodeId is null
        ObjectNode appendNull = mapper.createObjectNode()
                .put("op", "INSERT_NODE")
                .put("sheetId", "sheet-1")
                .putNull("afterNodeId");
        appendNull.putObject("node").put("id", "5").put("name", "Appended");
        assertThat(engine.applyOperation(doc, appendNull)).isTrue();
        assertThat(nodes.get(nodes.size() - 1).path("id").asText()).isEqualTo("5");

        // Fallback append when afterNodeId not found
        ObjectNode appendMissingAfter = mapper.createObjectNode()
                .put("op", "INSERT_NODE")
                .put("sheetId", "sheet-1")
                .put("afterNodeId", "does-not-exist");
        appendMissingAfter.putObject("node").put("id", "6").put("name", "Fallback");
        assertThat(engine.applyOperation(doc, appendMissingAfter)).isTrue();
        assertThat(nodes.get(nodes.size() - 1).path("id").asText()).isEqualTo("6");

        // Reject duplicate id, missing id, missing sheetId, non-object node, missing sheet
        assertThat(engine.applyOperation(doc, insertAfter)).isFalse();

        ObjectNode missingId = mapper.createObjectNode().put("op", "INSERT_NODE").put("sheetId", "sheet-1");
        missingId.putObject("node").put("id", "");
        assertThat(engine.applyOperation(doc, missingId)).isFalse();

        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "INSERT_NODE").put("sheetId", "").putObject("node").put("id", "x"))).isFalse();
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "INSERT_NODE").put("sheetId", "sheet-1").put("node", "bad"))).isFalse();
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "INSERT_NODE").put("sheetId", "missing").putObject("node").put("id", "x"))).isFalse();
    }

    @Test
    void setParentUpdatesAndClearsParentId() throws Exception {
        ObjectNode doc = sampleDoc();
        ObjectNode reparent = mapper.createObjectNode()
                .put("op", "SET_PARENT")
                .put("sheetId", "sheet-1")
                .put("nodeId", "3")
                .put("parentId", "2");
        assertThat(engine.applyOperation(doc, reparent)).isTrue();
        assertThat(doc.path("sheets").get(0).path("nodes").get(2).path("parentId").asText()).isEqualTo("2");

        ObjectNode makeRoot = mapper.createObjectNode()
                .put("op", "SET_PARENT")
                .put("sheetId", "sheet-1")
                .put("nodeId", "3")
                .putNull("parentId");
        assertThat(engine.applyOperation(doc, makeRoot)).isTrue();
        assertThat(doc.path("sheets").get(0).path("nodes").get(2).path("parentId").isNull()).isTrue();

        assertThat(engine.applyOperation(doc, reparent.deepCopy().put("sheetId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, reparent.deepCopy().put("nodeId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, reparent.deepCopy().put("sheetId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, reparent.deepCopy().put("nodeId", "999"))).isFalse();
    }

    @Test
    void swapNodesSwapsOrderAndRejectsInvalidIds() throws Exception {
        ObjectNode doc = sampleDoc();
        ObjectNode swap = mapper.createObjectNode()
                .put("op", "SWAP_NODES")
                .put("sheetId", "sheet-1")
                .put("nodeIdA", "2")
                .put("nodeIdB", "3");
        assertThat(engine.applyOperation(doc, swap)).isTrue();
        ArrayNode nodes = (ArrayNode) doc.path("sheets").get(0).path("nodes");
        assertThat(nodes.get(1).path("id").asText()).isEqualTo("3");
        assertThat(nodes.get(2).path("id").asText()).isEqualTo("2");

        assertThat(engine.applyOperation(doc, swap.deepCopy().put("nodeIdB", "2"))).isFalse();
        assertThat(engine.applyOperation(doc, swap.deepCopy().put("sheetId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, swap.deepCopy().put("nodeIdA", ""))).isFalse();
        assertThat(engine.applyOperation(doc, swap.deepCopy().put("nodeIdB", ""))).isFalse();
        assertThat(engine.applyOperation(doc, swap.deepCopy().put("sheetId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, swap.deepCopy().put("nodeIdA", "999"))).isFalse();
        assertThat(engine.applyOperation(doc, swap.deepCopy().put("nodeIdB", "999"))).isFalse();
    }

    @Test
    void deleteNodesRemovesMatchingIdsAndHandlesInvalidInputs() throws Exception {
        ObjectNode doc = sampleDoc();
        ObjectNode delete = mapper.createObjectNode()
                .put("op", "DELETE_NODES")
                .put("sheetId", "sheet-1");
        delete.putArray("nodeIds").add("2").add("3");
        assertThat(engine.applyOperation(doc, delete)).isTrue();
        ArrayNode nodes = (ArrayNode) doc.path("sheets").get(0).path("nodes");
        assertThat(nodes).hasSize(1);
        assertThat(nodes.get(0).path("id").asText()).isEqualTo("1");

        ObjectNode deleteMissing = mapper.createObjectNode().put("op", "DELETE_NODES").put("sheetId", "sheet-1");
        deleteMissing.putArray("nodeIds").add("999");
        assertThat(engine.applyOperation(doc, deleteMissing)).isFalse();

        ObjectNode deleteEmpty = mapper.createObjectNode().put("op", "DELETE_NODES").put("sheetId", "sheet-1");
        deleteEmpty.putArray("nodeIds");
        assertThat(engine.applyOperation(doc, deleteEmpty)).isFalse();

        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "DELETE_NODES").put("sheetId", "sheet-1").put("nodeIds", "bad"))).isFalse();
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "DELETE_NODES").put("sheetId", "missing").set("nodeIds", mapper.createArrayNode().add("1")))).isFalse();
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "DELETE_NODES").put("sheetId", "").set("nodeIds", mapper.createArrayNode().add("1")))).isFalse();
    }

    @Test
    void syncColumnsAndSetSchemaUpdateMetadataAndBackfillNodes() throws Exception {
        ObjectNode doc = sampleDoc();
        ObjectNode syncCols = mapper.createObjectNode()
                .put("op", "SYNC_COLUMNS")
                .put("sheetId", "sheet-1");
        ArrayNode cols = syncCols.putArray("columns");
        cols.addObject().put("key", "name").put("label", "Item");
        cols.addObject().put("key", "status").put("label", "Status");
        cols.addObject().put("key", "owner").put("label", "Owner");
        cols.addObject().put("key", "").put("label", "Blank Key Ignored");
        syncCols.putObject("columnSchemas").putObject("owner").put("type", "freeform");

        assertThat(engine.applyOperation(doc, syncCols)).isTrue();
        ObjectNode sheet = (ObjectNode) doc.path("sheets").get(0);
        assertThat(sheet.path("nodes").get(0).path("owner").asText()).isEqualTo("");
        assertThat(sheet.path("nodes").get(0).path("status").asText()).isEqualTo("Active");
        assertThat(sheet.path("columnSchemas").path("owner").path("type").asText()).isEqualTo("freeform");
        assertThat(engine.applyOperation(doc, syncCols.deepCopy().put("sheetId", "missing"))).isFalse();

        ObjectNode setSchema = mapper.createObjectNode()
                .put("op", "SET_SCHEMA")
                .put("sheetId", "sheet-1")
                .put("colKey", "owner");
        setSchema.putObject("schema").put("type", "enum").putArray("enumOptions").add("Alice").add("Bob");
        assertThat(engine.applyOperation(doc, setSchema)).isTrue();
        assertThat(sheet.path("columnSchemas").path("owner").path("type").asText()).isEqualTo("enum");

        assertThat(engine.applyOperation(doc, setSchema.deepCopy().put("sheetId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, setSchema.deepCopy().put("colKey", ""))).isFalse();
        assertThat(engine.applyOperation(doc, setSchema.deepCopy().put("schema", "bad"))).isFalse();
        assertThat(engine.applyOperation(doc, setSchema.deepCopy().put("sheetId", "missing"))).isFalse();
    }

    @Test
    void addRenameAndDeleteSheetEnforceRules() throws Exception {
        ObjectNode doc = sampleDoc();

        // Cannot delete last remaining sheet
        ObjectNode deleteOnly = mapper.createObjectNode().put("op", "DELETE_SHEET").put("sheetId", "sheet-1");
        assertThat(engine.applyOperation(doc, deleteOnly)).isFalse();

        // Add sheet strips expanded
        ObjectNode addSheet = mapper.createObjectNode().put("op", "ADD_SHEET");
        ObjectNode newSheet = addSheet.putObject("sheet").put("id", "sheet-2").put("name", "Sheet 2");
        newSheet.putArray("nodes").addObject().put("id", "n1").put("name", "Item").put("expanded", true);
        assertThat(engine.applyOperation(doc, addSheet)).isTrue();
        assertThat(doc.path("sheets")).hasSize(2);
        assertThat(doc.path("sheets").get(1).path("nodes").get(0).has("expanded")).isFalse();

        // Reject duplicate, empty id, non-object
        assertThat(engine.applyOperation(doc, addSheet)).isFalse();
        ObjectNode badSheet = mapper.createObjectNode().put("op", "ADD_SHEET");
        badSheet.putObject("sheet").put("id", "");
        assertThat(engine.applyOperation(doc, badSheet)).isFalse();
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "ADD_SHEET").put("sheet", "bad"))).isFalse();

        // Rename trims whitespace
        ObjectNode rename = mapper.createObjectNode()
                .put("op", "RENAME_SHEET")
                .put("sheetId", "sheet-2")
                .put("name", "  Renamed Sheet  ");
        assertThat(engine.applyOperation(doc, rename)).isTrue();
        assertThat(doc.path("sheets").get(1).path("name").asText()).isEqualTo("Renamed Sheet");
        assertThat(engine.applyOperation(doc, rename.deepCopy().put("name", "   "))).isFalse();
        assertThat(engine.applyOperation(doc, rename.deepCopy().put("sheetId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, rename.deepCopy().put("sheetId", "missing"))).isFalse();

        // Delete works when > 1 sheet exists
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "DELETE_SHEET").put("sheetId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "DELETE_SHEET").put("sheetId", ""))).isFalse();
        assertThat(engine.applyOperation(doc, mapper.createObjectNode().put("op", "DELETE_SHEET").put("sheetId", "sheet-2"))).isTrue();
        assertThat(doc.path("sheets")).hasSize(1);
    }

    @Test
    void reorderColumnsPinsPrimaryAndMergesConcurrentAndDeletedKeys() throws Exception {
        ObjectNode doc = sampleDoc();
        ArrayNode cols = (ArrayNode) doc.path("sheets").get(0).path("columns");
        cols.addObject().put("key", "owner").put("label", "Owner").put("width", "150px");
        cols.addObject().put("key", "notes").put("label", "Notes").put("width", "200px");

        // Normal reorder with duplicate, deleted key, and concurrently added column missing from request
        ObjectNode reorder = mapper.createObjectNode().put("op", "REORDER_COLUMNS").put("sheetId", "sheet-1");
        reorder.putArray("orderedKeys").add("name").add("owner").add("deleted_col").add("owner").add("status");
        assertThat(engine.applyOperation(doc, reorder)).isTrue();
        ObjectNode broadcast = engine.buildBroadcastPayload(doc, reorder, mapper);
        assertThat(broadcast.path("orderedKeys")).extracting(JsonNode::asText)
                .containsExactly("name", "owner", "status", "notes");

        // Reject name not first, non-string first, empty/missing array, missing sheet
        ObjectNode badOrder = mapper.createObjectNode().put("op", "REORDER_COLUMNS").put("sheetId", "sheet-1");
        badOrder.putArray("orderedKeys").add("status").add("name").add("owner").add("notes");
        assertThat(engine.applyOperation(doc, badOrder)).isFalse();

        ObjectNode nonTextFirst = mapper.createObjectNode().put("op", "REORDER_COLUMNS").put("sheetId", "sheet-1");
        nonTextFirst.putArray("orderedKeys").add(123).add("name");
        assertThat(engine.applyOperation(doc, nonTextFirst)).isFalse();

        ObjectNode emptyKeys = mapper.createObjectNode().put("op", "REORDER_COLUMNS").put("sheetId", "sheet-1");
        emptyKeys.putArray("orderedKeys");
        assertThat(engine.applyOperation(doc, emptyKeys)).isFalse();
        assertThat(engine.applyOperation(doc, reorder.deepCopy().put("sheetId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, reorder.deepCopy().put("sheetId", ""))).isFalse();
    }

    @Test
    void rowHeightsSetClampClearPruneOnDeleteAndSanitize() throws Exception {
        ObjectNode doc = sampleDoc();
        ObjectNode sheet = (ObjectNode) doc.path("sheets").get(0);

        // Set and clamp high/low
        ObjectNode setHigh = mapper.createObjectNode().put("op", "SET_ROW_HEIGHT")
                .put("sheetId", "sheet-1").put("nodeId", "2").put("heightPx", 999);
        assertThat(engine.applyOperation(doc, setHigh)).isTrue();
        assertThat(sheet.path("rowHeights").path("2").asInt()).isEqualTo(400);
        assertThat(engine.buildBroadcastPayload(doc, setHigh, mapper).path("heightPx").asInt()).isEqualTo(400);

        ObjectNode setLow = setHigh.deepCopy().put("nodeId", "3").put("heightPx", 5);
        assertThat(engine.applyOperation(doc, setLow)).isTrue();
        assertThat(sheet.path("rowHeights").path("3").asInt()).isEqualTo(24);

        // Reject invalid types and missing sheet/node
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("heightPx", 120.5))).isFalse();
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("heightPx", "120"))).isFalse();
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("heightPx", true))).isFalse();
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("nodeId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("sheetId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("sheetId", ""))).isFalse();

        // Deleting node 2 prunes rowHeights[2], keeps node 3
        ObjectNode deleteTwo = mapper.createObjectNode().put("op", "DELETE_NODES").put("sheetId", "sheet-1");
        deleteTwo.putArray("nodeIds").add("2");
        assertThat(engine.applyOperation(doc, deleteTwo)).isTrue();
        assertThat(sheet.path("rowHeights").has("2")).isFalse();
        assertThat(sheet.path("rowHeights").path("3").asInt()).isEqualTo(24);

        // Clearing node 3 via null drops empty rowHeights map
        ObjectNode clearThree = mapper.createObjectNode().put("op", "SET_ROW_HEIGHT")
                .put("sheetId", "sheet-1").put("nodeId", "3").putNull("heightPx");
        assertThat(engine.applyOperation(doc, clearThree)).isTrue();
        assertThat(sheet.has("rowHeights")).isFalse();
        assertThat(engine.buildBroadcastPayload(doc, clearThree, mapper).path("heightPx").isNull()).isTrue();

        // Missing heightPx also clears
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("nodeId", "1").put("heightPx", 80))).isTrue();
        ObjectNode clearMissingField = mapper.createObjectNode().put("op", "SET_ROW_HEIGHT")
                .put("sheetId", "sheet-1").put("nodeId", "1");
        assertThat(engine.applyOperation(doc, clearMissingField)).isTrue();
        assertThat(sheet.has("rowHeights")).isFalse();

        // CLEAR_ROW_HEIGHTS removes whole map
        assertThat(engine.applyOperation(doc, setHigh.deepCopy().put("nodeId", "1").put("heightPx", 120))).isTrue();
        ObjectNode clearAll = mapper.createObjectNode().put("op", "CLEAR_ROW_HEIGHTS").put("sheetId", "sheet-1");
        assertThat(engine.applyOperation(doc, clearAll)).isTrue();
        assertThat(sheet.has("rowHeights")).isFalse();
        assertThat(engine.buildBroadcastPayload(doc, clearAll, mapper).path("op").asText()).isEqualTo("CLEAR_ROW_HEIGHTS");
        assertThat(engine.applyOperation(doc, clearAll.deepCopy().put("sheetId", "missing"))).isFalse();
        assertThat(engine.applyOperation(doc, clearAll.deepCopy().put("sheetId", ""))).isFalse();
    }
}
