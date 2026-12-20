package com.yggdrasil.mcp.security;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class McpAuthAndDisabledIT {

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "mcp.auth.token=test-secret")
    class BearerAuthEnabled {
        @TempDir
        static Path tempDir;

        @DynamicPropertySource
        static void props(DynamicPropertyRegistry r) {
            r.add("spring.datasource.url", () -> "jdbc:sqlite:" + tempDir.resolve("auth-it.sqlite").toAbsolutePath());
        }

        @LocalServerPort
        int port;

        @Test
        void enforcesBearerTokenOnMcpEndpoint() throws Exception {
            HttpClient http = HttpClient.newHttpClient();
            String url = "http://localhost:" + port + "/mcp";
            String initBody = """
                    {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"auth-test","version":"1.0"}}}
                    """;

            HttpResponse<String> noToken = http.send(
                    HttpRequest.newBuilder(URI.create(url))
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json, text/event-stream")
                            .POST(HttpRequest.BodyPublishers.ofString(initBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(noToken.statusCode()).isEqualTo(401);
            assertThat(noToken.body()).contains("UNAUTHORIZED");

            HttpResponse<String> badToken = http.send(
                    HttpRequest.newBuilder(URI.create(url))
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json, text/event-stream")
                            .header("Authorization", "Bearer wrong")
                            .POST(HttpRequest.BodyPublishers.ofString(initBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(badToken.statusCode()).isEqualTo(401);

            HttpResponse<String> goodToken = http.send(
                    HttpRequest.newBuilder(URI.create(url))
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json, text/event-stream")
                            .header("Authorization", "Bearer test-secret")
                            .POST(HttpRequest.BodyPublishers.ofString(initBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(goodToken.statusCode()).isEqualTo(200);
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "mcp.enabled=false")
    class McpDisabled {
        @TempDir
        static Path tempDir;

        @DynamicPropertySource
        static void props(DynamicPropertyRegistry r) {
            r.add("spring.datasource.url", () -> "jdbc:sqlite:" + tempDir.resolve("disabled-it.sqlite").toAbsolutePath());
        }

        @LocalServerPort
        int port;

        @Test
        void mcpReturns404WhileWebUiRemainsActive() throws Exception {
            HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

            HttpResponse<String> mcpResp = http.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(mcpResp.statusCode()).isEqualTo(404);

            HttpResponse<String> rootResp = http.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(rootResp.statusCode()).isEqualTo(200);
            assertThat(rootResp.body()).contains("Yggdrasil Documents");
        }
    }
}
