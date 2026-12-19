package com.treegrid.collab.mcp.security;

import com.treegrid.collab.error.code.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Protects the embedded MCP Streamable HTTP endpoint (/mcp) with Origin allowlist validation (EC-25)
 * and optional static bearer token authentication (D3).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class McpSecurityFilter extends OncePerRequestFilter {
    private final String mcpEndpoint;
    private final List<Pattern> allowedOriginPatterns;
    private final byte[] expectedTokenBytes;

    public McpSecurityFilter(
            @Value("${spring.ai.mcp.server.streamable-http.mcp-endpoint:/mcp}") String mcpEndpoint,
            @Value("${mcp.allowed-origins:http://localhost:*,http://127.0.0.1:*,http://[::1]:*,https://localhost:*,https://127.0.0.1:*,https://[::1]:*}") String allowedOrigins,
            @Value("${mcp.auth.token:}") String authToken
    ) {
        this.mcpEndpoint = mcpEndpoint == null || mcpEndpoint.isBlank() ? "/mcp" : mcpEndpoint.trim();
        this.allowedOriginPatterns = compilePatterns(allowedOrigins);
        this.expectedTokenBytes = (authToken == null || authToken.isBlank())
                ? null
                : authToken.trim().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return true;
        }
        return !uri.equals(mcpEndpoint) && !uri.startsWith(mcpEndpoint + "/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !origin.isBlank() && !isAllowedOrigin(origin.trim())) {
            writeError(
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    ErrorCode.ORIGIN_FORBIDDEN,
                    "Origin '" + origin.replace("\"", "") + "' is not allowed for " + mcpEndpoint + "."
            );
            return;
        }

        if (expectedTokenBytes != null) {
            String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (!isValidBearerToken(authHeader)) {
                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                writeError(
                        response,
                        HttpServletResponse.SC_UNAUTHORIZED,
                        ErrorCode.UNAUTHORIZED,
                        "Missing or invalid bearer token."
                );
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean isAllowedOrigin(String origin) {
        String lower = origin.toLowerCase(Locale.ROOT);
        for (Pattern p : allowedOriginPatterns) {
            if (p.matcher(lower).matches()) {
                return true;
            }
        }
        return false;
    }

    private boolean isValidBearerToken(String authHeader) {
        if (authHeader == null || !authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return false;
        }
        String presented = authHeader.substring(7).trim();
        if (presented.isEmpty()) {
            return false;
        }
        byte[] presentedBytes = presented.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedTokenBytes, presentedBytes);
    }

    private void writeError(HttpServletResponse response, int status, ErrorCode code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String escapedMsg = message.replace("\\", "\\\\").replace("\"", "\\\"");
        response.getWriter().write(
                "{\"ok\":false,\"error\":{\"code\":\"" + code.name()
                        + "\",\"message\":\"" + escapedMsg
                        + "\",\"details\":{},\"retryable\":false}}"
        );
    }

    private static List<Pattern> compilePatterns(String raw) {
        List<Pattern> patterns = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return patterns;
        }
        for (String token : raw.split(",")) {
            String trimmed = token.trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty()) {
                continue;
            }
            StringBuilder regex = new StringBuilder("^");
            for (int i = 0; i < trimmed.length(); i++) {
                char c = trimmed.charAt(i);
                if (c == '*') {
                    regex.append(".*");
                } else {
                    regex.append(Pattern.quote(String.valueOf(c)));
                }
            }
            regex.append("$");
            patterns.add(Pattern.compile(regex.toString()));
        }
        return patterns;
    }
}
