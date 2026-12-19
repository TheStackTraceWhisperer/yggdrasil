# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Grooming (`SPEC-{{AREA}}-{{NNN}}`, `0.1.0-draft`). *(Remove draft caveat at Gate 2.)*

All acceptance criteria must be concrete and directly testable via automated tests, MCP Inspector, or live browser verification. Error codes referenced below are defined in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

---

## 1. Standard Conventions, Envelopes & Wire Payloads *(Keep applicable subsections)*

Describe any shared response envelope, optional common parameters (e.g., `expectedRevision`, `strictValidation`), or additive WebSocket/JSON payload shapes introduced or extended by this spec.

```json
{
  "op": "{{OPTIONAL_ADDITIVE_OP_OR_PAYLOAD_EXAMPLE}}",
  "field": "value"
}
```

- **Backward-compatibility note:** {{CONFIRM_OPTIONAL_ADDITIVE_FIELDS_OR_DEFAULT_BEHAVIOR}}

---

## 2. User Stories & Acceptance Criteria

### Epic 1: {{EPIC_1_NAME}}

#### `US-{{AREA}}-01` — {{SHORT_STORY_TITLE}}
> **As a** {{PERSONA}}, **I want** {{CAPABILITY}}, **so that** {{VALUE}}.

- **Given** {{PRECONDITION_HAPPY_PATH}},
  **When** {{ACTION}},
  **Then** {{OBSERVABLE_RESULT}}.
- **Given** {{PRECONDITION_EDGE_OR_ERROR_PATH}},
  **When** {{ACTION}},
  **Then** {{EXPECTED_GUARD_OR_ERROR_CODE}}.

#### `US-{{AREA}}-02` — {{SHORT_STORY_TITLE}}
> **As a** {{PERSONA}}, **I want** {{CAPABILITY}}, **so that** {{VALUE}}.

- **Given** {{PRECONDITION}},
  **When** {{ACTION}},
  **Then** {{OBSERVABLE_RESULT}}.

---

### Epic 2: {{EPIC_2_NAME}}

#### `US-{{AREA}}-03` — {{SHORT_STORY_TITLE}}
> **As a** {{PERSONA}}, **I want** {{CAPABILITY}}, **so that** {{VALUE}}.

- **Given** {{PRECONDITION}},
  **When** {{ACTION}},
  **Then** {{OBSERVABLE_RESULT}}.

---

## 3. Canonical Contract Catalog *(Keep only applicable tables)*

### 3.1 MCP Tools / API Endpoints *(Remove if not applicable)*

| Tool / Endpoint Name | Read/Write | Required Parameters | Optional Parameters | Engine Op / Side Effect |
| :--- | :--- | :--- | :--- | :--- |
| `{{tool_name}}` | Read \| Write | `{{req_params}}` | `{{opt_params}}` | {{WS_OP_OR_NONE}} |

### 3.2 WebSocket Messages / Operations *(Remove if not applicable)*

| Op Name | Direction | Persisted (`doc_ops`) | Key Fields | Notes |
| :--- | :--- | :---: | :--- | :--- |
| `{{OP_NAME}}` | Client → Server \| Server → All | Yes \| No | `{{fields}}` | {{NOTES}} |

### 3.3 UI Controls & Gestures *(Remove if not applicable)*

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| {{CONTROL_OR_GESTURE}} | {{ELEMENT_OR_POPOVER}} | {{KEYBOARD_SHORTCUT_OR_BUTTON}} | Shared \| Local \| Ephemeral |

### 3.4 MCP Resources / Prompts *(Remove if not applicable)*

| URI / Name | Type | MIME / Args | Size Policy / Purpose |
| :--- | :--- | :--- | :--- |
| `{{uri_or_prompt}}` | Resource \| Prompt | `{{mime_or_args}}` | {{POLICY_OR_PURPOSE}} |
