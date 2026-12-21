package com.hetanshi.streamtube.api.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/** Pushes live updates to signed-in users. The socket is one-way: clients listen but cannot send. */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final JwtDecoder jwtDecoder;

    public WebSocketConfig(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/queue");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (headers != null && headers.getCommand() != null) {
                    check(message, headers);
                }
                return message;
            }
        });
    }

    private void check(Message<?> message, StompHeaderAccessor headers) {
        StompCommand command = headers.getCommand();
        String destination = headers.getDestination();
        if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
            // Browsers cannot add headers to the WebSocket request, so the token arrives in the first frame.
            headers.setUser(authenticate(message, headers.getFirstNativeHeader(HttpHeaders.AUTHORIZATION)));
        } else if (command == StompCommand.SEND) {
            throw new MessageDeliveryException(message, "Clients cannot send messages");
        } else if (command == StompCommand.SUBSCRIBE
                && (destination == null || !destination.startsWith("/user/queue/"))) {
            throw new MessageDeliveryException(message, "Clients can only listen to their own queues");
        }
    }

    private JwtAuthenticationToken authenticate(Message<?> message, String header) {
        if (header != null && header.startsWith("Bearer ")) {
            try {
                return new JwtAuthenticationToken(jwtDecoder.decode(header.substring(7)));
            } catch (JwtException e) {
                // Reported below, like a missing token.
            }
        }
        throw new MessageDeliveryException(message, "A valid access token is required");
    }
}
