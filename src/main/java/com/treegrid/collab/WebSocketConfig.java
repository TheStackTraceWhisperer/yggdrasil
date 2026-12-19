package com.treegrid.collab;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private static final int MAX_WS_BUFFER_BYTES = 2 * 1024 * 1024;

    private final DocWebSocketHandler docWebSocketHandler;

    public WebSocketConfig(DocWebSocketHandler docWebSocketHandler) {
        this.docWebSocketHandler = docWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(docWebSocketHandler, "/ws/doc/{docId}")
                .setAllowedOrigins("*");
    }

    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(MAX_WS_BUFFER_BYTES);
        container.setMaxBinaryMessageBufferSize(MAX_WS_BUFFER_BYTES);
        return container;
    }
}