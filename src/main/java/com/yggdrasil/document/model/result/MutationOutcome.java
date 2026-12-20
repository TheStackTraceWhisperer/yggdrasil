package com.yggdrasil.document.model.result;

import com.yggdrasil.document.validation.ValidationWarning;

import java.util.List;
import java.util.Map;

/**
 * Outcome produced by applying a single mutation against a working document copy.
 */
public record MutationOutcome(
        Map<String, Object> resultEntry,
        List<ValidationWarning> warnings,
        List<String> broadcastPayloads
) {}
