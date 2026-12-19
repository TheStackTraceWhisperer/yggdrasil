package com.treegrid.collab.mcp.prompt;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.springaicommunity.mcp.annotation.McpArg;
import org.springaicommunity.mcp.annotation.McpPrompt;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Exposes optional workflow prompts defined by SPEC-MCP-001 (02 Section 3.3).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class TreeGridMcpPrompts {

    @McpPrompt(
            name = "summarize_sheet",
            title = "Summarize Sheet",
            description = "Guides the LLM to call get_document_summary and get_sheet and produce an executive status/owner/blocker rollup."
    )
    public GetPromptResult summarizeSheet(
            @McpArg(name = "docId", description = "Document identifier.", required = true) String docId,
            @McpArg(name = "sheetId", description = "Sheet identifier.", required = true) String sheetId
    ) {
        String text = """
                Produce an executive rollup for Tree-Grid document '%s', sheet '%s':
                1. Call get_document_summary(docId="%s") to inspect columns, schemas, node count, and depth.
                2. Call get_sheet(docId="%s", sheetId="%s", format="tree") (using maxDepth or columns projection if large).
                3. Summarize:
                   - Total items and distribution by status/env
                   - Blocked or deprecated items requiring attention
                   - Ownership load and items missing an owner
                   - Key notes or next steps
                """.formatted(docId, sheetId, docId, docId, sheetId);
        return new GetPromptResult(
                "Executive summary prompt for sheet " + sheetId + " in document " + docId,
                List.of(new PromptMessage(Role.USER, new TextContent(text)))
        );
    }

    @McpPrompt(
            name = "audit_schema_violations",
            title = "Audit Schema Violations",
            description = "Guides the LLM to call search_nodes(onlyInvalid=true) and propose minimal batch_mutate fixes for user approval."
    )
    public GetPromptResult auditSchemaViolations(
            @McpArg(name = "docId", description = "Document identifier.", required = true) String docId,
            @McpArg(name = "sheetId", description = "Sheet identifier.", required = true) String sheetId
    ) {
        String text = """
                Audit column schema compliance for Tree-Grid document '%s', sheet '%s':
                1. Call get_document_summary(docId="%s") to inspect columnSchemas on sheet '%s'.
                2. Call search_nodes(docId="%s", sheetId="%s", onlyInvalid=true, includeAncestors=true).
                3. List every violating cell with its node path, current value, and violation reason.
                4. Propose a minimal batch_mutate payload (using expectedRevision) to fix the violations, and ask for user confirmation before applying mutations.
                """.formatted(docId, sheetId, docId, sheetId, docId, sheetId);
        return new GetPromptResult(
                "Schema compliance audit prompt for sheet " + sheetId + " in document " + docId,
                List.of(new PromptMessage(Role.USER, new TextContent(text)))
        );
    }

    @McpPrompt(
            name = "plan_subtree_breakdown",
            title = "Plan Subtree Breakdown",
            description = "Guides the LLM to inspect an existing branch and insert structured child items using batch_mutate."
    )
    public GetPromptResult planSubtreeBreakdown(
            @McpArg(name = "docId", description = "Document identifier.", required = true) String docId,
            @McpArg(name = "sheetId", description = "Sheet identifier.", required = true) String sheetId,
            @McpArg(name = "parentNodeId", description = "Parent node ID under which child items will be planned.", required = true) String parentNodeId,
            @McpArg(name = "goal", description = "Objective to decompose into hierarchical child items.", required = true) String goal
    ) {
        String text = """
                Break down the goal below under parent node '%s' in Tree-Grid document '%s', sheet '%s':
                Goal: %s

                Steps:
                1. Call get_document_summary(docId="%s") to learn column keys and schemas.
                2. Call get_sheet(docId="%s", sheetId="%s", format="tree", rootNodeId="%s").
                3. Insert top-level child items first using batch_mutate with insert_node operations targeting parentId="%s" (note: intra-batch references to newly created IDs are not supported).
                4. For deeper levels, issue sequential level-by-level batch_mutate calls using the nodeIds returned in data.results[].
                """.formatted(parentNodeId, docId, sheetId, goal, docId, docId, sheetId, parentNodeId, parentNodeId);
        return new GetPromptResult(
                "Subtree breakdown prompt for node " + parentNodeId + " in document " + docId,
                List.of(new PromptMessage(Role.USER, new TextContent(text)))
        );
    }
}
