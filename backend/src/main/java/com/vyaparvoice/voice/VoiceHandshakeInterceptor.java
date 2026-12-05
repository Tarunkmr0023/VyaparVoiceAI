package com.vyaparvoice.voice;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.UnauthorizedAccessException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class VoiceHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_STORE_CONTEXT = "vyaparvoice.storeContext";

    private final VoiceWsTicketService ticketService;

    public VoiceHandshakeInterceptor(VoiceWsTicketService ticketService) {
        this.ticketService = ticketService;
    }

    @Override
    public boolean beforeHandshake(
        ServerHttpRequest request,
        ServerHttpResponse response,
        WebSocketHandler wsHandler,
        Map<String, Object> attributes
    ) {
        MultiValueMap<String, String> queryParams = UriComponentsBuilder.fromUri(request.getURI())
            .build()
            .getQueryParams();
        String rawTicket = queryParams.getFirst("ticket");
        try {
            StoreContext ctx = ticketService.consumeTicket(rawTicket);
            attributes.put(ATTR_STORE_CONTEXT, ctx);
            return true;
        } catch (UnauthorizedAccessException ex) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        } catch (Exception ex) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(
        ServerHttpRequest request,
        ServerHttpResponse response,
        WebSocketHandler wsHandler,
        Exception exception
    ) {
        // No-op
    }
}
