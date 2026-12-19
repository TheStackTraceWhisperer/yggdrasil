package com.treegrid.collab.mcp.validation;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.JsonSchema;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Enforces strict JSON-RPC -32602 validation on MCP tool calls for unknown parameters (EC-15)
 * and missing required parameters before delegating to annotated @McpTool methods.
 */
@Configuration
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class McpToolValidationConfig {

    @Bean
    public static BeanPostProcessor mcpToolStrictValidationPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                if (bean instanceof SyncToolSpecification spec) {
                    return wrapSpec(spec);
                }
                if (bean instanceof List<?> list && !list.isEmpty() && list.getFirst() instanceof SyncToolSpecification) {
                    List<SyncToolSpecification> wrapped = new ArrayList<>(list.size());
                    for (Object item : list) {
                        if (item instanceof SyncToolSpecification spec) {
                            wrapped.add(wrapSpec(spec));
                        } else {
                            return bean;
                        }
                    }
                    return wrapped;
                }
                return bean;
            }
        };
    }

    private static SyncToolSpecification wrapSpec(SyncToolSpecification spec) {
        Tool original = spec.tool();
        JsonSchema origSchema = original.inputSchema();
        if (origSchema == null) {
            return spec;
        }
        Map<String, Object> properties = origSchema.properties() == null ? Map.of() : origSchema.properties();
        List<String> required = origSchema.required() == null ? List.of() : origSchema.required();
        Set<String> allowedKeys = properties.keySet();

        JsonSchema strictSchema = new JsonSchema(
                origSchema.type(),
                origSchema.properties(),
                origSchema.required(),
                false,
                origSchema.defs(),
                origSchema.definitions()
        );

        Tool strictTool = Tool.builder()
                .name(original.name())
                .title(original.title())
                .description(original.description())
                .inputSchema(strictSchema)
                .outputSchema(original.outputSchema())
                .annotations(original.annotations())
                .meta(original.meta())
                .build();

        var delegate = spec.callHandler();
        return SyncToolSpecification.builder()
                .tool(strictTool)
                .callHandler((exchange, request) -> {
                    validateArguments(original.name(), allowedKeys, required, request);
                    return delegate.apply(exchange, request);
                })
                .build();
    }

    private static void validateArguments(
            String toolName,
            Set<String> allowedKeys,
            List<String> required,
            CallToolRequest request
    ) {
        Map<String, Object> args = (request == null || request.arguments() == null) ? Map.of() : request.arguments();

        List<String> unknown = new ArrayList<>();
        for (String key : args.keySet()) {
            if (!allowedKeys.contains(key)) {
                unknown.add(key);
            }
        }
        if (!unknown.isEmpty()) {
            throw McpError.builder(ErrorCodes.INVALID_PARAMS)
                    .message("Unknown parameter(s) for tool '" + toolName + "': " + String.join(", ", unknown))
                    .build();
        }

        for (String req : required) {
            boolean allowNullValue = "set_cell".equals(toolName) && "value".equals(req);
            if (!args.containsKey(req) || (!allowNullValue && args.get(req) == null)) {
                throw McpError.builder(ErrorCodes.INVALID_PARAMS)
                        .message("Missing required parameter '" + req + "' for tool '" + toolName + "'.")
                        .build();
            }
        }
    }
}
