package com.remote.websocket.client;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.remote.service.SessionPermissionService;
import com.remote.websocket.client.service.ClientBroadcastService;
import com.remote.websocket.client.service.ClientSessionService;
import com.remote.websocket.client.service.CommandAuthorizationService;
import com.remote.websocket.client.service.CommandDispatchService;
import com.remote.websocket.client.service.RemoteFileWebSocketService;
import com.remote.websocket.client.service.WebRtcSignallingService;
import com.remote.websocket.common.WebSocketMessageSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;

import static com.remote.common.ServerConstants.PROFILE_PERSONAL;
import static com.remote.common.ServerConstants.PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT;

@Slf4j
@Component
public class WebSocketClientHandler extends TextWebSocketHandler {

    private final SessionPermissionService sessionPermissionService;
    private final ClientSessionService clientSessionService;
    private final RemoteFileWebSocketService remoteFileWebSocketService;
    private final CommandAuthorizationService commandAuthorizationService;
    private final ClientBroadcastService clientBroadcastService;
    private final CommandDispatchService commandDispatchService;
    private final WebSocketMessageSender webSocketMessageSender;
    private final WebRtcSignallingService webRtcSignallingService;
    private final ObjectMapper objectMapper;

    public WebSocketClientHandler(
            SessionPermissionService sessionPermissionService,
            ClientSessionService clientSessionService,
            RemoteFileWebSocketService remoteFileWebSocketService,
            CommandAuthorizationService commandAuthorizationService,
            ClientBroadcastService clientBroadcastService,
            CommandDispatchService commandDispatchService,
            WebSocketMessageSender webSocketMessageSender,
            WebRtcSignallingService webRtcSignallingService,
            ObjectMapper objectMapper
    ) {
        this.sessionPermissionService = sessionPermissionService;
        this.clientSessionService = clientSessionService;
        this.remoteFileWebSocketService = remoteFileWebSocketService;
        this.commandAuthorizationService = commandAuthorizationService;
        this.clientBroadcastService = clientBroadcastService;
        this.commandDispatchService = commandDispatchService;
        this.webSocketMessageSender = webSocketMessageSender;
        this.webRtcSignallingService = webRtcSignallingService;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        log.info(
                "Web client connected: sessionId={}",
                session.getId()
        );
    }

    @Override
    protected void handleTextMessage(
            WebSocketSession session,
            TextMessage message
    ) throws IOException {
        String payload = message.getPayload();

        JsonNode json =
                objectMapper.readTree(payload);

        if (!json.has("type")) {
            return;
        }

        String type =
                json.get("type").asString();

        log.debug(
                "WebSocket message received: sessionId={}, type={}, payloadLength={}",
                session.getId(),
                type,
                payload.length()
        );

        if ("ping".equals(type)) {
            webSocketMessageSender.send(
                    session,
                    new TextMessage(
                            payload.replace(
                                    "\"ping\"",
                                    "\"pong\""
                            )
                    )
            );
            return;
        }

        if ("watch".equals(type)) {
            // A second watch replaces the previous authorization.
            webRtcSignallingService.closeForViewer(session);
            String profile =
                    json.has("profile")
                            ? json.get("profile").asString(PROFILE_PERSONAL)
                            : PROFILE_PERSONAL;

            profile =
                    normalizeConnectionProfile(profile);

            clientSessionService.handleWatch(
                    session,
                    json,
                    profile
            );
            return;
        }

        if ("watch_auth_renew".equals(type)) {
            JsonNode tokenNode = json.get("token");

            String token = tokenNode != null && tokenNode.isTextual()
                    ? tokenNode.asString()
                    : null;

            var renewed = clientSessionService.renewAuthorization(
                    session,
                    token
            );

            if (renewed.isEmpty()) {
                try {
                    sendDenied(
                            session,
                            "watch_revoked",
                            "Authorization renewal denied"
                    );
                } finally {
                    session.close(CloseStatus.POLICY_VIOLATION);
                }

                return;
            }

            ObjectNode response = objectMapper.createObjectNode()
                    .put("type", "watch_auth_renewed")
                    .put("authExpiresAt", renewed.get().toEpochMilli());

            webSocketMessageSender.send(
                    session,
                    new TextMessage(response.toString())
            );

            return;
        }

        if ("metrics".equals(type)) {
            clientSessionService.handleMetrics(
                    session,
                    json
            );
            return;
        }

        if ("stop".equals(type)) {
            webRtcSignallingService.closeForViewer(session);
            clientSessionService.closeSession(session);
            remoteFileWebSocketService.removeOwnerSession(session);
            return;
        }

        if ("webrtc_signal_open".equals(type)) {
            Long pcId = parsePcId(json);
            if (!isAuthorizedPc(session, pcId)) {
                sendDenied(session, "webrtc_signal_denied", "No authorized watch for this PC");
                return;
            }
            String connectionId = webRtcSignallingService.open(session, pcId);
            if (connectionId == null) {
                sendDenied(session, "webrtc_signal_denied", "Agent is unavailable");
                return;
            }
            return;
        }

        if ("webrtc_signal_send".equals(type)) {
            JsonNode id = json.get("connectionId");
            JsonNode signal = json.get("signal");
            if (id == null || !id.isTextual() || id.asString().isBlank()
                    || signal == null || !signal.isObject()
                    || !webRtcSignallingService.fromViewer(session, id.asString(), signal)) {
                sendDenied(session, "webrtc_signal_denied", "Invalid or unauthorized signalling session");
            }
            return;
        }

        if ("webrtc_signal_close".equals(type)) {
            JsonNode id = json.get("connectionId");
            if (id != null && id.isTextual() && !id.asString().isBlank()) {
                webRtcSignallingService.closeForViewer(session, id.asString());
            }
            return;
        }

        if ("command".equals(type)) {
            handleCommand(
                    session,
                    json
            );
            return;
        }

        if ("remote_file_list".equals(type)
                || "remote_file_download".equals(type)) {
            Long pcId = parsePcId(json);
            if (!isAuthorizedPc(session, pcId)) {
                sendDenied(session, "file_denied", "No authorized watch for this PC");
                return;
            }

            String profile = clientSessionService.getProfile(session.getId());
            String username = clientSessionService.getUsername(session.getId());

            if ("remote_file_list".equals(type)) {
                remoteFileWebSocketService.handleRemoteFileList(
                        session, json, profile, username
                );
            } else {
                remoteFileWebSocketService.handleRemoteFileDownload(
                        session, json, profile, username
                );
            }
            return;
        }

        if ("settings".equals(type)) {
            Long pcId = parsePcId(json);
            String profile = clientSessionService.getProfile(session.getId());

            // Настройки пока разрешены только владельцу через personal.
            // Для education/support понадобится отдельная permission policy.
            if (!isAuthorizedPc(session, pcId)
                    || !PROFILE_PERSONAL.equals(profile)) {
                sendDenied(session, "settings_denied", "Settings are not allowed");
                return;
            }

            commandDispatchService.sendSettings(pcId, json);
            webSocketMessageSender.send(
                    session,
                    new TextMessage("{\"type\":\"settings_applied\"}")
            );
            return;
        }
    }

    public void forwardRemoteFileMessage(
            JsonNode json
    ) throws IOException {
        remoteFileWebSocketService.forwardRemoteFileMessage(
                json
        );
    }

    private void handleCommand(
            WebSocketSession session,
            JsonNode json
    ) throws IOException {
        Long pcId = parsePcId(json);
        JsonNode actionNode = json.get("action");
        if (pcId == null || actionNode == null
                || !actionNode.isTextual()
                || actionNode.asString().isBlank()) {
            sendDenied(session, "command_denied", "Invalid command payload");
            return;
        }

        String action = actionNode.asString();
        if (!isAuthorizedPc(session, pcId)) {
            sendDenied(session, "command_denied", "No authorized watch for this PC");
            return;
        }

        String profile =
                normalizeConnectionProfile(
                        clientSessionService.getProfile(
                                session.getId()
                        )
                );

        String username =
                clientSessionService.getUsername(
                        session.getId()
                );

        boolean allowed =
                commandAuthorizationService.isAllowed(
                        profile,
                        action,
                        username,
                        pcId,
                        json
                );

        if (!allowed) {
            String errorJson =
                    objectMapper.createObjectNode()
                            .put("type", "command_denied")
                            .put("profile", profile)
                            .put("action", action)
                            .put(
                                    "message",
                                    "Command is not allowed for current scenario"
                            )
                            .toString();

            webSocketMessageSender.send(
                    session,
                    new TextMessage(errorJson)
            );

            log.warn(
                    "Command denied: profile={}, action={}, username={}, educationCode={}, supportCode={}, sessionId={}",
                    profile,
                    action,
                    username,
                    json.has("educationCode")
                            ? json.get("educationCode").asString()
                            : "none",
                    json.has("supportCode")
                            ? json.get("supportCode").asString()
                            : "none",
                    session.getId()
            );

            return;
        }

        ObjectNode command =
                (ObjectNode) json.deepCopy();

        command.put(
                "profile",
                profile
        );

        commandDispatchService.dispatch(
                pcId,
                command
        );

        log.debug(
                "Command allowed: profile={}, action={}, username={}, pcId={}",
                profile,
                action,
                username,
                pcId
        );
    }

    public void broadcastFileProgress(
            Long pcId,
            JsonNode progressJson
    ) {
        clientBroadcastService.broadcastFileProgress(
                pcId,
                progressJson
        );
    }

    @Override
    public void afterConnectionClosed(
            WebSocketSession session,
            CloseStatus status
    ) {
        webRtcSignallingService.closeForViewer(session);
        clientSessionService.closeSession(session);
        remoteFileWebSocketService.removeOwnerSession(session);

        log.info(
                "Web client disconnected: sessionId={}, status={}",
                session.getId(),
                status
        );
    }

    private Long parsePcId(JsonNode json) {
        if (json == null) {
            return null;
        }
        JsonNode node = json.get("pcId");
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            return null;
        }
        long value = node.asLong();
        return value > 0 ? value : null;
    }

    private boolean isAuthorizedPc(WebSocketSession session, Long pcId) {
        return pcId != null
                && clientSessionService.isWatchingPc(session.getId(), pcId);
    }

    private void sendDenied(
            WebSocketSession session,
            String type,
            String message
    ) throws IOException {
        String json = objectMapper.createObjectNode()
                .put("type", type)
                .put("message", message)
                .toString();
        webSocketMessageSender.send(session, new TextMessage(json));
    }

    private String normalizeConnectionProfile(String profile) {
        if (PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT.equals(profile)) {
            return profile;
        }

        return sessionPermissionService.normalizeProfile(profile);
    }
}
