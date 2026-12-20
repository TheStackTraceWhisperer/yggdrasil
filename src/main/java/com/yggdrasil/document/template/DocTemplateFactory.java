package com.yggdrasil.document.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Factory for default documents, default sheets, template-copied sheets, and default column schemas.
 */
@Component
public class DocTemplateFactory {

    public ObjectNode createDefaultDocument(
            ObjectMapper mapper,
            String sheetId,
            String initialSheetName,
            boolean includeDefaultColumns
    ) {
        ObjectNode doc = mapper.createObjectNode();
        doc.putArray("sheets").add(createDefaultSheet(mapper, sheetId, initialSheetName, includeDefaultColumns));
        return doc;
    }

    public ObjectNode createDefaultSheet(
            ObjectMapper mapper,
            String sheetId,
            String name,
            boolean includeDefaultColumns
    ) {
        ObjectNode sheet = mapper.createObjectNode();
        sheet.put("id", sheetId);
        sheet.put("name", name);
        ArrayNode columns = sheet.putArray("columns");
        ObjectNode schemas = sheet.putObject("columnSchemas");

        if (includeDefaultColumns) {
            addColumnDef(columns, "name", "Item (Tree)", "34%");
            addColumnDef(columns, "env", "Env", "12%");
            addColumnDef(columns, "status", "Status", "13%");
            addColumnDef(columns, "owner", "Owner", "14%");
            addColumnDef(columns, "notes", "Notes", "27%");

            schemas.set("name", defaultSchema(mapper, "freeform", List.of()));
            schemas.set("env", defaultSchema(mapper, "enum", List.of("NON-PROD", "PROD")));
            schemas.set("status", defaultSchema(mapper, "enum", List.of("Active", "Draft", "Deprecated", "Blocked")));
            schemas.set("owner", defaultSchema(mapper, "freeform", List.of()));
            schemas.set("notes", defaultSchema(mapper, "freeform", List.of()));
        } else {
            addColumnDef(columns, "name", "Item (Tree)", "100%");
            schemas.set("name", defaultSchema(mapper, "freeform", List.of()));
        }

        sheet.putArray("nodes");
        return sheet;
    }

    public ObjectNode createSheetFromTemplate(
            ObjectMapper mapper,
            String sheetId,
            String name,
            ObjectNode templateSheet
    ) {
        ObjectNode sheet = mapper.createObjectNode();
        sheet.put("id", sheetId);
        sheet.put("name", name);
        ArrayNode colsCopy = copyTemplateColumns(mapper, templateSheet.get("columns"));
        sheet.set("columns", colsCopy);
        JsonNode srcSchemas = templateSheet.get("columnSchemas");
        sheet.set("columnSchemas", srcSchemas instanceof ObjectNode obj ? obj.deepCopy() : mapper.createObjectNode());
        sheet.putArray("nodes");
        return sheet;
    }

    public ObjectNode defaultSchema(ObjectMapper mapper, String type, List<String> enumOptions) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", type);
        schema.put("minNum", "");
        schema.put("maxNum", "");
        schema.put("integerOnly", false);
        ArrayNode arr = schema.putArray("enumOptions");
        for (String opt : enumOptions) {
            arr.add(opt);
        }
        schema.put("minDate", "");
        schema.put("maxDate", "");
        return schema;
    }

    private ArrayNode copyTemplateColumns(ObjectMapper mapper, JsonNode srcCols) {
        ArrayNode colsCopy = mapper.createArrayNode();
        if (srcCols instanceof ArrayNode arr) {
            for (JsonNode c : arr) {
                if (c instanceof ObjectNode colObj) {
                    ObjectNode cleanCol = colObj.deepCopy();
                    cleanCol.remove("hidden");
                    colsCopy.add(cleanCol);
                }
            }
        }
        if (colsCopy.isEmpty()) {
            addColumnDef(colsCopy, "name", "Item (Tree)", "100%");
        }
        return colsCopy;
    }

    private void addColumnDef(ArrayNode columns, String key, String label, String width) {
        ObjectNode col = columns.addObject();
        col.put("key", key);
        col.put("label", label);
        col.put("width", width);
    }
}
