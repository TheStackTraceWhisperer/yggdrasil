# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-{{AREA}}-{{NNN}}`, `0.1.0-draft`). *(Update at Gate 2/3.)*

---

## 1. Problem Statement

{{ONE_TO_TWO_SENTENCE_CONTEXT_GROUNDED_IN_CURRENT_APP}} Today, in its current state (`v0.1.0`):

1. **{{GAP_1_TITLE}}.** {{CONCRETE_GAP_CITING_REAL_FILES_OR_BEHAVIOR}}
2. **{{GAP_2_TITLE}}.** {{CONCRETE_GAP_CITING_REAL_FILES_OR_BEHAVIOR}}
3. **{{GAP_3_TITLE}}.** {{CONCRETE_GAP_CITING_REAL_FILES_OR_BEHAVIOR}}

**Goal:** {{MEASURABLE_OUTCOME_THIS_SPEC_ACHIEVES}}

---

## 2. Current Application Overview

Summarize the relevant layers as they exist *today* before this specification is implemented:

- **HTTP / Routing (`DocController.java`):** {{CURRENT_RELEVANT_DETAIL_OR_NA}}
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`):** {{CURRENT_RELEVANT_DETAIL_OR_NA}}
- **Service / Engine (`DocService.java`, `DocRoomEngine.java`, `SheetSchemaValidator.java`):** {{CURRENT_RELEVANT_DETAIL_OR_NA}}
- **MCP Surface (`YggdrasilMcpTools.java`, `YggdrasilMcpResources.java`, `YggdrasilMcpPrompts.java`):** {{CURRENT_RELEVANT_DETAIL_OR_NA}}
- **Persistence (`SqliteDocStore.java`):** {{CURRENT_RELEVANT_DETAIL_OR_NA}}
- **Frontend (`src/main/resources/static/index.html`):** {{CURRENT_RELEVANT_DETAIL_WITH_LINE_OR_SECTION_REFS}}

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        A1["{{ACTOR_OR_LAYER_A}}"] -->|"{{CURRENT_FLOW}}"| B1["{{COMPONENT_B}}"]
        B1 --> C1["{{CURRENT_LIMITATION}}"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-{{AREA}}-{{NNN}})"]
        A2["{{ACTOR_OR_LAYER_A}}"] -->|"{{TARGET_FLOW}}"| B2["{{TARGET_COMPONENT}}"]
        B2 --> C2["{{TARGET_OUTCOME}}"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **{{PERSONA_1}}** | {{INTERFACE}} | {{GOALS_AND_EXPECTATIONS}} |
| **P2** | **{{PERSONA_2}}** | {{INTERFACE}} | {{GOALS_AND_EXPECTATIONS}} |
| **P3** | **{{PERSONA_3}}** | {{INTERFACE}} | {{GOALS_AND_EXPECTATIONS}} |
| **P4** | **{{PERSONA_4}}** | {{INTERFACE}} | {{GOALS_AND_EXPECTATIONS}} |

---

## 4. Core Business Use Cases

1. **{{USE_CASE_1_NAME}}:** {{WHO_DOES_WHAT_AND_WHAT_THEY_OBSERVE}}
2. **{{USE_CASE_2_NAME}}:** {{WHO_DOES_WHAT_AND_WHAT_THEY_OBSERVE}}
3. **{{USE_CASE_3_NAME}}:** {{WHO_DOES_WHAT_AND_WHAT_THEY_OBSERVE}}

---

## 5. Business & Operational Success Criteria

*(Mark as "Draft — Subject to Grooming" until Gate 2.)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **{{CATEGORY_1_EG_PERFORMANCE}}** | {{HOW_MEASURED}} | {{QUANTIFIED_TARGET}} |
| **{{CATEGORY_2_EG_CONSISTENCY}}** | {{HOW_MEASURED}} | {{QUANTIFIED_TARGET}} |
| **{{CATEGORY_3_EG_SAFETY}}** | {{HOW_MEASURED}} | {{QUANTIFIED_TARGET}} |
| **Backward Compatibility** | Breaking changes to existing `/ws/doc/{docId}`, MCP contracts, or legacy `yggdrasil.sqlite` snapshots | `0` *(or state explicit exceptions)* |
