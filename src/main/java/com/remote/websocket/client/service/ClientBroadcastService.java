package com.remote.websocket.client.service;

import tools.jackson.databind.JsonNode;
import com.remote.websocket.common.WebSocketMessageSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;

@Slf4j
@Service
public class ClientBroadcastService {

    private final ClientViewerRegistry clientViewerRegistry;
    private final WebSocketMessageSender webSocketMessageSender;

    public ClientBroadcastService(ClientViewerRegistry clientViewerRegistry,
                                  WebSocketMessageSender webSocketMessageSender) {
        this.clientViewerRegistry = clientViewerRegistry;
        this.webSocketMessageSender = webSocketMessageSender;
    }

    public void broadcastFileProgress(Long pcId, JsonNode progressJson) {
        for (WebSocketSession session : clientViewerRegistry.getViewers(pcId)) {
            if (session.isOpen()) {
                try {
                    webSocketMessageSender.send(
                            session,
                            new TextMessage(progressJson.toString())
                    );
                } catch (IOException e) {
                    log.warn(
                            "Failed to send file progress: pcId={}, sessionId={}",
                            pcId,
                            session.getId(),
                            e
                    );
                }
            }
        }
    }
}