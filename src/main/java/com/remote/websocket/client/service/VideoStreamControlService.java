package com.remote.websocket.client.service;

import com.remote.websocket.agent.service.AgentSessionRegistry;
import com.remote.websocket.common.WebSocketMessageSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Set;

/**
 * Coordinates authorized viewer membership with the agent video lifecycle.
 * All registry transitions and video commands go through one lock.
 *
 * Call only after watch authorization succeeds. Do not call the registry's
 * add/remove compatibility methods from other viewer-lifecycle paths.
 */
@Slf4j
@Service
public class VideoStreamControlService {

    private final ClientViewerRegistry viewerRegistry;
    private final AgentSessionRegistry agentSessionRegistry;
    private final WebSocketMessageSender messageSender;

    public VideoStreamControlService(
            ClientViewerRegistry viewerRegistry,
            AgentSessionRegistry agentSessionRegistry,
            WebSocketMessageSender messageSender
    ) {
        this.viewerRegistry = viewerRegistry;
        this.agentSessionRegistry = agentSessionRegistry;
        this.messageSender = messageSender;
    }

    /** Call after a successful watch authorization. */
    public synchronized void viewerJoined(Long pcId, WebSocketSession session) {
        ClientViewerRegistry.ViewerTransition change =
                viewerRegistry.addViewerWithTransition(pcId, session);

        if (change.firstViewerJoined()) {
            sendVideoControl(pcId, "start");
        }
    }

    /** Call when a viewer stops watching or its WebSocket closes. */
    public synchronized void viewerDisconnected(WebSocketSession session) {
        Set<ClientViewerRegistry.ViewerTransition> changes =
                viewerRegistry.removeSessionEverywhereWithTransitions(session);

        for (ClientViewerRegistry.ViewerTransition change : changes) {
            if (change.lastViewerLeft()) {
                sendVideoControl(change.pcId(), "stop");
            }
        }
    }

    /**
     * Called after the agent has received its successful registration reply.
     * A newly connected agent must receive a fresh start request only if
     * authorized viewers are still present.
     */
    public synchronized void agentRegistered(Long pcId) {
        if (pcId != null && viewerRegistry.getViewerCount(pcId) > 0) {
            sendVideoControl(pcId, "start");
        }
    }

    private void sendVideoControl(Long pcId, String action) {
        WebSocketSession agentSession = agentSessionRegistry.getByPcId(pcId);

        if (agentSession == null || !agentSession.isOpen()) {
            log.debug("Video control deferred; agent offline: pcId={}, action={}",
                    pcId, action);
            return;
        }

        // The action is selected on the server, never taken from client JSON.
        String payload = "{\"type\":\"video_control\",\"action\":\""
                + action + "\"}";

        try {
            messageSender.send(agentSession, new TextMessage(payload));
            log.info("Video control sent: pcId={}, action={}", pcId, action);
        } catch (IOException | RuntimeException e) {
            // The current registry state remains authoritative. On reconnect
            // the new agent session is reconciled by agentRegistered().
            log.warn("Failed to send video control: pcId={}, action={}, cause={}",
                    pcId, action, e.toString());
        }
    }
}
