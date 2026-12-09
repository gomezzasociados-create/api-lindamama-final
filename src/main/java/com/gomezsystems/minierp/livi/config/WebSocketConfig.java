package com.gomezsystems.minierp.livi.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        // Topics para el monitor 3D (/topic/robot-state) y el panel remoto (/topic/telemetry)
        config.enableSimpleBroker("/topic");
        config.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Endpoint STOMP WebSocket nativo de baja latencia
        registry.addEndpoint("/ws-robot")
                .setAllowedOriginPatterns("*");

        // Fallback SockJS opcional
        registry.addEndpoint("/ws-robot-sockjs")
                .setAllowedOriginPatterns("*")
                .withSockJS();
    }
}
