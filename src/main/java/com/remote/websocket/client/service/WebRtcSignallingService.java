package com.remote.websocket.client.service;

import com.remote.websocket.agent.service.AgentSessionRegistry;
import com.remote.websocket.common.WebSocketMessageSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Routes GStreamer signalling over already authorized browser and agent WebSockets.
 * This class does not expose an HTTP/WebSocket endpoint on its own.
 * Call open() only for a browser session that has passed watch authorization.
 */
@Slf4j
@Service
public class WebRtcSignallingService {

    private static final int MAX_SIGNAL_PAYLOAD_CHARS = 128_000;

    private final ClientSessionService clientSessionService;
    private final AgentSessionRegistry agentSessionRegistry;
    private final WebSocketMessageSender sender;
    private final ObjectMapper mapper;

    // Guarded by this (not ConcurrentHashMap: transitions involve several maps).
    private final Map<String, Bridge> bridges = new HashMap<>();
    private final Map<String, Set<String>> byViewerSession = new HashMap<>();

    public WebRtcSignallingService(
            ClientSessionService clientSessionService,
            AgentSessionRegistry agentSessionRegistry,
            WebSocketMessageSender sender,
            ObjectMapper mapper
    ) {
        this.clientSessionService = clientSessionService;
        this.agentSessionRegistry = agentSessionRegistry;
        this.sender = sender;
        this.mapper = mapper;
    }

    /** Return the server-generated connection id, or null if not authorized/available. */
    public synchronized String open(WebSocketSession viewer, Long pcId) throws IOException {
        if (viewer == null || !viewer.isOpen() || pcId == null || pcId <= 0
                || !clientSessionService.isWatchingPc(viewer.getId(), pcId)) {
            return null;
        }

        WebSocketSession agent = agentSessionRegistry.getByPcId(pcId);
        if (agent == null || !agent.isOpen()) {
            return null;
        }

        String id = UUID.randomUUID().toString();
        Bridge bridge = new Bridge(pcId, viewer, agent);
        bridges.put(id, bridge);
        byViewerSession.computeIfAbsent(viewer.getId(), ignored -> new HashSet<>()).add(id);

        ObjectNode command = mapper.createObjectNode();
        command.put("type", "webrtc_signal_open");
        command.put("viewerId", id);
        command.put("pcId", pcId);
        try {
            sender.send(agent, new TextMessage(command.toString()));

            ObjectNode response = mapper.createObjectNode();
            response.put("type", "webrtc_signal_opened");
            response.put("pcId", pcId);
            response.put("connectionId", id);
            sender.send(viewer, new TextMessage(response.toString()));
        } catch (IOException | RuntimeException ex) {
            close(id);
            throw ex;
        }
        return id;
    }

    /** Forward only protocol messages from the owner of an active authorized watch. */
    public synchronized boolean fromViewer(WebSocketSession viewer, String connectionId, JsonNode signal)
            throws IOException {
        Bridge bridge = bridges.get(connectionId);
        if (bridge == null || viewer == null || viewer != bridge.viewer()
                || !viewer.isOpen() || signal == null || !signal.isObject()
                || !clientSessionService.isWatchingPc(viewer.getId(), bridge.pcId())
                || !currentAgent(bridge)) {
            return false;
        }

        String payload = signal.toString();
        if (payload.length() > MAX_SIGNAL_PAYLOAD_CHARS) {
            return false;
        }
        ObjectNode command = mapper.createObjectNode();
        command.put("type", "webrtc_signal_send");
        command.put("viewerId", connectionId);
        command.set("payload", signal);
        sender.send(bridge.agent(), new TextMessage(command.toString()));
        return true;
    }

    /** Agent replies are accepted only from the exact current agent connection for that PC. */
    public synchronized boolean fromAgent(WebSocketSession agent, JsonNode json) throws IOException {
        if (agent == null || json == null || !json.isObject()) {
            return false;
        }
        JsonNode idNode = json.get("viewerId");
        if (idNode == null || !idNode.isTextual()) {
            return false;
        }
        String id = idNode.asString();
        Bridge bridge = bridges.get(id);
        if (bridge == null || agent != bridge.agent() || !currentAgent(bridge)
                || !bridge.viewer().isOpen()
                || !clientSessionService.isWatchingPc(bridge.viewer().getId(), bridge.pcId())) {
            return false;
        }

        // Prevent the agent from choosing an arbitrary envelope or viewer.
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "webrtc_signal");
        response.put("connectionId", id);
        JsonNode signal = json.get("payload");
        if (signal != null && signal.isObject()) {
            if (signal.toString().length() > MAX_SIGNAL_PAYLOAD_CHARS) {
                return false;
            }
            response.set("signal", signal);
        } else {
            JsonNode event = json.get("event");
            if (event == null || !event.isTextual()) {
                return false;
            }
            response.put("event", event.asString());
        }
        sender.send(bridge.viewer(), new TextMessage(response.toString()));
        return true;
    }

    /** Call before removing the viewer's authorized watch. */
    public synchronized void closeForViewer(WebSocketSession viewer) {
        if (viewer == null) {
            return;
        }
        Set<String> ids = byViewerSession.get(viewer.getId());
        if (ids == null) {
            return;
        }
        for (String id : Set.copyOf(ids)) {
            close(id);
        }
    }

    /** Call on agent disconnect, passing the disconnecting session. */
    public synchronized void closeForAgent(WebSocketSession agent) {
        if (agent == null) {
            return;
        }
        for (String id : Set.copyOf(bridges.keySet())) {
            Bridge bridge = bridges.get(id);
            if (bridge != null && bridge.agent() == agent) {
                close(id);
            }
        }
    }

    public synchronized void closeForViewer(WebSocketSession viewer, String connectionId) {
        Bridge bridge = bridges.get(connectionId);
        if (viewer != null && bridge != null && bridge.viewer() == viewer) {
            close(connectionId);
        }
    }

    private boolean currentAgent(Bridge bridge) {
        WebSocketSession current = agentSessionRegistry.getByPcId(bridge.pcId());
        return current == bridge.agent() && current != null && current.isOpen();
    }

    private void close(String id) {
        Bridge bridge = forget(id);
        if (bridge == null || !bridge.agent().isOpen() || !currentAgent(bridge)) {
            return;
        }
        ObjectNode command = mapper.createObjectNode();
        command.put("type", "webrtc_signal_close");
        command.put("viewerId", id);
        try {
            sender.send(bridge.agent(), new TextMessage(command.toString()));
        } catch (IOException | RuntimeException ex) {
            log.warn(
                    "Unable to deliver signalling close: connectionId={}, pcId={}",
                    id, bridge.pcId(), ex
            );

            try {
                if (bridge.agent().isOpen()) {
                    bridge.agent().close(CloseStatus.SERVER_ERROR);
                }
            } catch (IOException | RuntimeException closeException) {
                log.error(
                        "Unable to disconnect agent after signalling close failure: pcId={}",
                        bridge.pcId(), closeException
                );
            }
        }
    }

    private Bridge forget(String id) {
        Bridge bridge = bridges.remove(id);
        if (bridge == null) {
            return null;
        }
        Set<String> ids = byViewerSession.get(bridge.viewer().getId());
        if (ids != null) {
            ids.remove(id);
            if (ids.isEmpty()) {
                byViewerSession.remove(bridge.viewer().getId());
            }
        }
        return bridge;
    }

    private record Bridge(Long pcId, WebSocketSession viewer, WebSocketSession agent) {}
}
