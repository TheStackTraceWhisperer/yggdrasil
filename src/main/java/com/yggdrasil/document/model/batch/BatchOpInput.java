package com.yggdrasil.document.model.batch;

import java.util.Map;

/**
 * Single operation descriptor inside a {@code batch_mutate} request.
 */
public record BatchOpInput(String tool, Map<String, Object> args) {}
