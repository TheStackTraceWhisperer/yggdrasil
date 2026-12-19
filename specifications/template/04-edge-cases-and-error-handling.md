# 04 — Edge Cases & Error Handling

> **Status:** Draft — Grooming (`SPEC-{{AREA}}-{{NNN}}`, `0.1.0-draft`). *(Update at Gate 2/3.)*

---

## 1. Error Contract Architecture *(Remove or trim if pure UI spec with no new API/protocol errors)*

Separate **protocol/transport errors** from **domain/execution errors**:

### 1.1 Protocol / Transport Errors
- List HTTP status codes (e.g., `401`, `403`, `404`) or JSON-RPC codes (`-32700`, `-32600`, `-32601`, `-32602`, `-32603`) triggered by this spec.

### 1.2 Domain / Tool Error Envelope
```json
{
  "ok": false,
  "error": {
    "code": "{{ERROR_CODE}}",
    "message": "{{HUMAN_READABLE_MESSAGE}}",
    "details": {},
    "retryable": false,
    "suggestion": "{{ACTIONABLE_RECOVERY_HINT}}"
  }
}
```

### 1.3 Canonical Error Code Catalog *(List only new or directly relevant codes)*

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `{{ERROR_CODE}}` | Tool (`isError`) \| HTTP `4xx` | Yes \| No | {{TRIGGER_CONDITION}} |

---

## 2. Edge Case Matrix (`EC-{{AREA}}-01`–`EC-{{AREA}}-{{XX}}`)

Group related edge cases under short category headings (e.g., *Concurrency & Sync*, *Layout & Interaction*, *Validation & Bounds*, *Scale & Performance*, *Security & Persistence*).

### Category A: {{CATEGORY_A_NAME}}

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-{{AREA}}-01** | **{{SCENARIO}}** | {{WHAT_HAPPENS_TODAY}} | {{HOW_TARGET_HANDLES_IT}} | {{RESULT_OR_ERROR_CODE}} |
| **EC-{{AREA}}-02** | **{{SCENARIO}}** | {{WHAT_HAPPENS_TODAY}} | {{HOW_TARGET_HANDLES_IT}} | {{RESULT_OR_ERROR_CODE}} |

### Category B: {{CATEGORY_B_NAME}}

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-{{AREA}}-03** | **{{SCENARIO}}** | {{WHAT_HAPPENS_TODAY}} | {{HOW_TARGET_HANDLES_IT}} | {{RESULT_OR_ERROR_CODE}} |
| **EC-{{AREA}}-04** | **{{SCENARIO}}** | {{WHAT_HAPPENS_TODAY}} | {{HOW_TARGET_HANDLES_IT}} | {{RESULT_OR_ERROR_CODE}} |
