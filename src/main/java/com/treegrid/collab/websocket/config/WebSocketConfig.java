package com.treegrid.collab.websocket.config;

import com.treegrid.collab.websocket.handler.DocWebSocketHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.util.Arrays;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private static final int MAX_WS_BUFFER_BYTES = 2 * 1024 * 1024;

    private final DocWebSocketHandler docWebSocketHandler;
    private final String[] allowedOriginPatterns;

    public WebSocketConfig(
            DocWebSocketHandler docWebSocketHandler,
            @Value("${ws.allowed-origin-patterns:http://localhost:*,http://127.0.0.1:*,http://[::1]:*,https://localhost:*,https://127.0.0.1:*,https://[::1]:*}") String allowedOriginPatterns
    ) {
        this.docWebSocketHandler = docWebSocketHandler;
        this.allowedOriginPatterns = Arrays.stream(allowedOriginPatterns.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(docWebSocketHandler, "/ws/doc/{docId}")
                .setAllowedOriginPatterns(allowedOriginPatterns);
    }

    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(MAX_WS_BUFFER_BYTES);
        container.setMaxBinaryMessageBufferSize(MAX_WS_BUFFER_BYTES);
        return container;
    }
}
