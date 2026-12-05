package com.vyaparvoice.voice;

import com.vyaparvoice.common.AppCorsProperties;
import jakarta.websocket.server.ServerContainer;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final VoiceLiveWebSocketHandler voiceHandler;
    private final VoiceHandshakeInterceptor voiceHandshakeInterceptor;
    private final AppCorsProperties corsProperties;

    public WebSocketConfig(
        VoiceLiveWebSocketHandler voiceHandler,
        VoiceHandshakeInterceptor voiceHandshakeInterceptor,
        AppCorsProperties corsProperties
    ) {
        this.voiceHandler = voiceHandler;
        this.voiceHandshakeInterceptor = voiceHandshakeInterceptor;
        this.corsProperties = corsProperties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(voiceHandler, "/api/v1/voice/live")
            .addInterceptors(voiceHandshakeInterceptor)
            .setAllowedOrigins(corsProperties.normalizedAllowedOrigins().toArray(String[]::new));
    }

    @Bean
    public ServletContextInitializer webSocketBufferInitializer() {
        return servletContext -> {
            Object attr = servletContext.getAttribute("jakarta.websocket.server.ServerContainer");
            if (attr instanceof ServerContainer container) {
                container.setDefaultMaxTextMessageBufferSize(512 * 1024);
                container.setDefaultMaxBinaryMessageBufferSize(512 * 1024);
            }
        };
    }
}
