package com.vyaparvoice.voice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceClientMessage;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceServerEvent;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class VoiceLiveWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(VoiceLiveWebSocketHandler.class);

    private final VoiceSessionManager sessionManager;
    private final ObjectMapper objectMapper;
    private final Map<String, Object> sendLocks = new ConcurrentHashMap<>();

    public VoiceLiveWebSocketHandler(VoiceSessionManager sessionManager, ObjectMapper objectMapper) {
        this.sessionManager = sessionManager;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Object attr = session.getAttributes().get(VoiceHandshakeInterceptor.ATTR_STORE_CONTEXT);
        if (!(attr instanceof StoreContext ctx)) {
            sendEvent(session, VoiceServerEvent.builder("error", session.getId())
                .status("ERROR")
                .errorCode("AUTHENTICATION_REQUIRED")
                .message("Authenticated WebSocket ticket is required")
                .recoverable(false)
                .build());
            try {
                session.close(CloseStatus.POLICY_VIOLATION);
            } catch (IOException ignored) {
            }
            return;
        }
        sendLocks.put(session.getId(), new Object());
        sessionManager.registerTransport(session.getId(), ctx.storeId(), () -> closeTransportSafely(session));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Object attr = session.getAttributes().get(VoiceHandshakeInterceptor.ATTR_STORE_CONTEXT);
        if (!(attr instanceof StoreContext ctx)) {
            return;
        }
        try {
            VoiceClientMessage clientMsg = objectMapper.readValue(message.getPayload(), VoiceClientMessage.class);
            sessionManager.handleClientMessage(
                session.getId(),
                ctx,
                clientMsg,
                event -> sendEvent(session, event)
            );
        } catch (Exception ex) {
            log.warn("Invalid WebSocket voice frame from {}: {}", session.getId(), ex.getMessage());
            sendEvent(session, VoiceServerEvent.builder("error", session.getId())
                .status("ERROR")
                .errorCode("INVALID_JSON_FRAME")
                .message("Malformed voice protocol message")
                .recoverable(true)
                .build());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sendLocks.remove(session.getId());
        sessionManager.unregisterTransport(session.getId());
        sessionManager.endSession(session.getId(), "Client disconnected (" + status.getCode() + ")");
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("Voice WebSocket transport error on {}: {}", session.getId(), exception.getMessage());
        sendLocks.remove(session.getId());
        sessionManager.unregisterTransport(session.getId());
        sessionManager.endSession(session.getId(), "WebSocket transport error");
    }

    private void closeTransportSafely(WebSocketSession session) {
        sendLocks.remove(session.getId());
        try {
            if (session.isOpen()) {
                session.close(CloseStatus.POLICY_VIOLATION.withReason("Store session logged out"));
            }
        } catch (IOException ignored) {
        }
    }

    private void sendEvent(WebSocketSession session, VoiceServerEvent event) {
        if (!session.isOpen()) {
            return;
        }
        Object lock = sendLocks.computeIfAbsent(session.getId(), k -> new Object());
        synchronized (lock) {
            if (!session.isOpen()) {
                return;
            }
            try {
                session.sendMessage(new TextMessage(objectMapper.writeValueAsString(event)));
            } catch (Exception ex) {
                log.debug("Failed to send WS event to {}: {}", session.getId(), ex.getMessage());
            }
        }
    }
}
