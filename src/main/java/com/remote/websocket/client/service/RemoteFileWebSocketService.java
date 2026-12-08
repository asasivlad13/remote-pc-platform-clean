package com.remote.websocket.client.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.remote.education.service.EducationControlService;
import com.remote.support.service.SupportSessionService;
import com.remote.websocket.agent.AgentWebSocketHandler;
import com.remote.websocket.common.WebSocketMessageSender;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.remote.common.ServerConstants.MESSAGE_REMOTE_FILE_DOWNLOAD;
import static com.remote.common.ServerConstants.MESSAGE_REMOTE_FILE_DOWNLOAD_COMPLETE;
import static com.remote.common.ServerConstants.MESSAGE_REMOTE_FILE_ERROR;
import static com.remote.common.ServerConstants.MESSAGE_REMOTE_FILE_LIST;
import static com.remote.common.ServerConstants.MESSAGE_REMOTE_FILE_LIST_RESULT;
import static com.remote.common.ServerConstants.PROFILE_EDUCATION_STUDENT;
import static com.remote.common.ServerConstants.PROFILE_PERSONAL;
import static com.remote.common.ServerConstants.PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT;

@Service
public class RemoteFileWebSocketService {

    private final AgentWebSocketHandler agentWebSocketHandler;
    private final EducationControlService educationControlService;
    private final SupportSessionService supportSessionService;
    private final WebSocketMessageSender webSocketMessageSender;
    private final ObjectMapper objectMapper;

    private final ClientSessionService clientSessionService;

    private final Map<String, FileRequestOwner> requestOwners =
            new ConcurrentHashMap<>();

    private record FileRequestOwner(
            WebSocketSession session,
            Long pcId,
            String clientRequestId,
            ClientSessionService.WatchContext watch
    ) {
    }

    public RemoteFileWebSocketService(
            @Lazy AgentWebSocketHandler agentWebSocketHandler,
            EducationControlService educationControlService,
            SupportSessionService supportSessionService,
            WebSocketMessageSender webSocketMessageSender,
            ObjectMapper objectMapper,
            ClientSessionService clientSessionService
    ) {
        this.agentWebSocketHandler = agentWebSocketHandler;
        this.educationControlService = educationControlService;
        this.supportSessionService = supportSessionService;
        this.webSocketMessageSender = webSocketMessageSender;
        this.objectMapper = objectMapper;
        this.clientSessionService = clientSessionService;
    }

    public void handleRemoteFileList(
            WebSocketSession session,
            JsonNode json,
            String profile,
            String username,
            Long educationSessionId,
            Long supportSessionId
    ) throws IOException {
        if (!json.has("pcId")) {
            sendError(
                    session,
                    null,
                    "PC is not specified"
            );
            return;
        }

        Long pcId =
                json.get("pcId").asLong();

        String requestId =
                json.has("requestId")
                        ? json.get("requestId").asString()
                        : UUID.randomUUID().toString();

        String path =
                json.has("path") && !json.get("path").isNull()
                        ? json.get("path").asString()
                        : "ROOTS";

        if (!isAccessAllowed(
                profile,
                username,
                pcId,
                educationSessionId,
                supportSessionId
        )) {
            sendError(
                    session,
                    requestId,
                    "Доступ к файлам удалённого ПК запрещён для текущего сценария"
            );
            return;
        }

        String internalRequestId = UUID.randomUUID().toString();

        FileRequestOwner owner = new FileRequestOwner(
                session,
                pcId,
                requestId,
                new ClientSessionService.WatchContext(
                        profile,
                        username,
                        educationSessionId,
                        supportSessionId
                )
        );

        requestOwners.put(internalRequestId, owner);

        ObjectNode command =
                objectMapper.createObjectNode();

        command.put(
                "type",
                MESSAGE_REMOTE_FILE_LIST
        );

        command.put(
                "requestId",
                internalRequestId
        );

        command.put(
                "path",
                path
        );

        try {
            agentWebSocketHandler.sendCommandToAgent(
                    pcId,
                    command
            );
        } catch (IOException | RuntimeException exception) {
            requestOwners.remove(internalRequestId, owner);
            throw exception;
        }
    }

    public void handleRemoteFileDownload(
            WebSocketSession session,
            JsonNode json,
            String profile,
            String username,
            Long educationSessionId,
            Long supportSessionId
    ) throws IOException {
        if (!json.has("pcId") || !json.has("path")) {
            sendError(
                    session,
                    null,
                    "PC or file path is not specified"
            );
            return;
        }

        Long pcId =
                json.get("pcId").asLong();

        String requestId =
                json.has("requestId")
                        ? json.get("requestId").asString()
                        : UUID.randomUUID().toString();

        String path =
                json.get("path").asString();

        if (!isAccessAllowed(
                profile,
                username,
                pcId,
                educationSessionId,
                supportSessionId
        )) {
            sendError(
                    session,
                    requestId,
                    "Скачивание файлов с удалённого ПК запрещено для текущего сценария"
            );
            return;
        }

        String internalRequestId = UUID.randomUUID().toString();

        FileRequestOwner owner = new FileRequestOwner(
                session,
                pcId,
                requestId,
                new ClientSessionService.WatchContext(
                        profile,
                        username,
                        educationSessionId,
                        supportSessionId
                )
        );

        requestOwners.put(internalRequestId, owner);

        ObjectNode command =
                objectMapper.createObjectNode();

        command.put(
                "type",
                MESSAGE_REMOTE_FILE_DOWNLOAD
        );

        command.put(
                "requestId",
                internalRequestId
        );

        command.put(
                "path",
                path
        );

        try {
            agentWebSocketHandler.sendCommandToAgent(
                    pcId,
                    command
            );
        } catch (IOException | RuntimeException exception) {
            requestOwners.remove(internalRequestId, owner);
            throw exception;
        }
    }

    public void forwardRemoteFileMessage(
            Long pcId,
            JsonNode json
    ) throws IOException {
        if (pcId == null || json == null || !json.isObject()) {
            return;
        }

        JsonNode requestNode = json.get("requestId");

        if (requestNode == null || !requestNode.isTextual()) {
            return;
        }

        String requestId = requestNode.asString();

        if (requestId.isBlank()) {
            return;
        }

        FileRequestOwner owner = requestOwners.get(requestId);

        if (owner == null || !pcId.equals(owner.pcId())) {
            return;
        }

        if (!owner.session().isOpen()) {
            requestOwners.remove(requestId, owner);
            return;
        }

        var currentWatch = clientSessionService.getWatchContext(
                owner.session().getId(),
                owner.pcId()
        );

        if (!owner.watch().equals(currentWatch)) {
            requestOwners.remove(requestId, owner);
            return;
        }

        if (!isAccessAllowed(
                currentWatch.profile(),
                currentWatch.username(),
                owner.pcId(),
                currentWatch.educationSessionId(),
                currentWatch.supportSessionId()
        )) {
            if (requestOwners.remove(requestId, owner)) {
                sendError(
                        owner.session(),
                        owner.clientRequestId(),
                        "Доступ к файлам удалённого ПК отозван"
                );
            }
            return;
        }

        if (requestOwners.get(requestId) != owner) {
            return;
        }

        ObjectNode response = (ObjectNode) json.deepCopy();
        response.put("requestId", owner.clientRequestId());

        String type = response.has("type")
                ? response.get("type").asString()
                : "";

        boolean completed =
                MESSAGE_REMOTE_FILE_LIST_RESULT.equals(type)
                        || MESSAGE_REMOTE_FILE_DOWNLOAD_COMPLETE.equals(type)
                        || MESSAGE_REMOTE_FILE_ERROR.equals(type);

        try {
            webSocketMessageSender.send(
                    owner.session(),
                    new TextMessage(
                            objectMapper.writeValueAsString(response)
                    )
            );
        } catch (IOException | RuntimeException exception) {
            requestOwners.remove(requestId, owner);
            throw exception;
        } finally {
            if (completed) {
                requestOwners.remove(requestId, owner);
            }
        }
    }

    public void removeOwnerSession(WebSocketSession session) {
        requestOwners.entrySet()
                .removeIf(entry ->
                        entry.getValue().session().getId()
                                .equals(session.getId())
                );
    }

    private boolean isAccessAllowed(
            String profile,
            String username,
            Long pcId,
            Long educationSessionId,
            Long supportSessionId
    ) {
        if (PROFILE_PERSONAL.equals(profile)) {
            return true;
        }

        if (PROFILE_EDUCATION_STUDENT.equals(profile)) {
            return educationControlService.hasAuthorizedControl(
                    username,
                    educationSessionId,
                    pcId,
                    true
            );
        }

        if (PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT.equals(profile)) {
            return supportSessionId != null
                    && !"unknown".equals(username)
                    && supportSessionService.hasOperatorControl(
                    username,
                    supportSessionId,
                    pcId
            );
        }

        return false;
    }

    private void sendError(
            WebSocketSession session,
            String requestId,
            String message
    ) throws IOException {
        ObjectNode error =
                objectMapper.createObjectNode();

        error.put(
                "type",
                MESSAGE_REMOTE_FILE_ERROR
        );

        if (requestId != null) {
            error.put(
                    "requestId",
                    requestId
            );
        }

        error.put(
                "message",
                message
        );

        webSocketMessageSender.send(
                session,
                new TextMessage(
                        error.toString()
                )
        );
    }
}