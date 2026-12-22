package com.yggdrasil.mcp.validation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.JsonSchema;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.jspecify.annotations.Nullable;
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

    /**
     * Overrides Spring AI's default {@code mcpServerObjectMapper} (which sets {@code Include.NON_NULL})
     * so {@code convertValue} preserves explicit {@code null} map entries such as {@code set_row_height(heightPx: null)}
     * and {@code set_cell(value: null)}. MCP schema records retain {@code @JsonInclude(NON_ABSENT)} on outbound JSON.
     */
    @Bean(name = "mcpServerObjectMapper", defaultCandidate = false)
    public static ObjectMapper mcpServerObjectMapper() {
        return JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT)
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .serializationInclusion(JsonInclude.Include.ALWAYS)
                .findAndAddModules()
                .build();
    }

    @Bean
    public static BeanPostProcessor mcpToolStrictValidationPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                if (bean instanceof SyncToolSpecification spec) {
                    return wrapSpec(spec);
                }
                if (bean instanceof List<?> list && !list.isEmpty() && list.getFirst() instanceof SyncToolSpecification) {
                    return wrapSpecList(bean, list);
                }
                return bean;
            }
        };
    }

    private static Object wrapSpecList(Object originalBean, List<?> list) {
        List<SyncToolSpecification> wrapped = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof SyncToolSpecification spec)) {
                return originalBean;
            }
            wrapped.add(wrapSpec(spec));
        }
        return wrapped;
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
                origSchema.type(), origSchema.properties(), origSchema.required(),
                false, origSchema.defs(), origSchema.definitions()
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
            @Nullable CallToolRequest request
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
            boolean allowNullValue = ("set_cell".equals(toolName) && "value".equals(req))
                    || ("set_row_height".equals(toolName) && "heightPx".equals(req));
            if (!args.containsKey(req) || (!allowNullValue && args.get(req) == null)) {
                throw McpError.builder(ErrorCodes.INVALID_PARAMS)
                        .message("Missing required parameter '" + req + "' for tool '" + toolName + "'.")
                        .build();
            }
        }
    }
}
