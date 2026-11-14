package com.solvehelp.platform.config;

import com.solvehelp.platform.web.room.ChildRoomHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
public class ChildRoomWebSocketConfig implements WebSocketConfigurer {

    private final ChildRoomHandler handler;

    public ChildRoomWebSocketConfig(ChildRoomHandler handler) {
        this.handler = handler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/rooms").setAllowedOriginPatterns("*");
    }

    @Bean
    public ServletServerContainerFactoryBean childRoomContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(8 * 1024);
        container.setMaxSessionIdleTimeout(30L * 60L * 1000L);
        return container;
    }
}
