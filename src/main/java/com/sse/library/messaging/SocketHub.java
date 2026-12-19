package com.sse.library.messaging;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sse.library.security.JwtService;
import com.sse.library.user.UserRepository;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

@Configuration
@EnableWebSocket
@Profile("!bootstrap")
public class SocketHub implements WebSocketConfigurer {
    private final Map<BigInteger, WebSocketSession> clients = new ConcurrentHashMap<>();
    private final ObjectMapper json;
    private final JwtService jwt;
    private final UserRepository users;

    public SocketHub(ObjectMapper json, JwtService jwt, UserRepository users) {
        this.json = json; this.jwt = jwt; this.users = users;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new TextWebSocketHandler() {
            @Override public void afterConnectionEstablished(WebSocketSession session) {
                BigInteger id = (BigInteger) session.getAttributes().get("userId");
                WebSocketSession wrapped = new ConcurrentWebSocketSessionDecorator(session, 5000, 1024 * 1024);
                close(clients.put(id, wrapped));
            }

            @Override public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                BigInteger id = (BigInteger) session.getAttributes().get("userId");
                clients.computeIfPresent(id, (key, current) -> current.getId().equals(session.getId()) ? null : current);
            }

            @Override public void handleTransportError(WebSocketSession session, Throwable exception) {
                close(session);
            }
        }, "/api/ws").setAllowedOriginPatterns("*").addInterceptors(new HandshakeInterceptor() {
            @Override public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                                      WebSocketHandler handler, Map<String,Object> attributes) {
                try {
                    String token = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
                    BigInteger id = jwt.verify(token);
                    if (users.findById(id).filter(u -> u.active()).isEmpty()) throw new IllegalArgumentException();
                    attributes.put("userId", id);
                    return true;
                } catch (RuntimeException exception) {
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    return false;
                }
            }
            @Override public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                                 WebSocketHandler handler, Exception exception) {}
        });
    }

    public void afterCommit(BigInteger receiver, String type, Object data) {
        Runnable send = () -> send(receiver, type, data);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { send.run(); }
            });
        } else send.run();
    }

    private void send(BigInteger receiver, String type, Object data) {
        WebSocketSession session = clients.get(receiver);
        if (session == null) return;
        try {
            session.sendMessage(new TextMessage(json.writeValueAsString(
                    Map.of("type", type, "receiverId", receiver, "data", data))));
        } catch (IOException | RuntimeException exception) {
            clients.remove(receiver, session);
            close(session);
        }
    }

    private void close(WebSocketSession session) {
        if (session != null) {
            try { session.close(); } catch (IOException ignored) {}
        }
    }
}
