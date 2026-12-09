package com.remote.websocket.agent.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.remote.pc.model.Pc;
import com.remote.pc.model.PcConnectionStatus;
import com.remote.pc.repository.PcRepository;
import com.remote.websocket.common.WebSocketMessageSender;
import com.remote.websocket.client.service.VideoStreamControlService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class AgentSessionService {

    private static final String OWNER_EMAIL_ATTRIBUTE = "agentOwnerEmail";

    private static final int MAX_MAC_ADDRESS_LENGTH =
            50;

    private static final int MAX_DEVICE_NAME_LENGTH =
            255;

    private static final int MAX_OS_NAME_LENGTH =
            100;

    private static final int MAX_OS_VERSION_LENGTH =
            100;

    private static final int MAX_AGENT_VERSION_LENGTH =
            50;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AgentPcRegistrationService agentPcRegistrationService;
    private final PcRepository pcRepository;
    private final AgentSessionRegistry agentSessionRegistry;
    private final TransactionTemplate revocationTransaction;
    private final WebSocketMessageSender webSocketMessageSender;
    private final VideoStreamControlService videoStreamControlService;

    public AgentSessionService(
            AgentPcRegistrationService agentPcRegistrationService,
            PcRepository pcRepository,
            AgentSessionRegistry agentSessionRegistry,
            WebSocketMessageSender webSocketMessageSender,
            VideoStreamControlService videoStreamControlService,
            PlatformTransactionManager transactionManager
    ) {

        this.agentPcRegistrationService =
                agentPcRegistrationService;

        this.pcRepository =
                pcRepository;

        this.agentSessionRegistry =
                agentSessionRegistry;

        this.webSocketMessageSender =
                webSocketMessageSender;

        this.videoStreamControlService =
                videoStreamControlService;

        this.revocationTransaction =
                new TransactionTemplate(transactionManager);

        this.revocationTransaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );
    }

    public synchronized void register(
            WebSocketSession session,
            JsonNode json
    ) throws IOException {

        if (!hasRequiredText(
                json,
                "pcName"
        )) {
            rejectRegistration(
                    session,
                    "PC name is missing"
            );
            return;
        }

        if (!hasRequiredText(
                json,
                "installationId"
        )) {
            rejectRegistration(
                    session,
                    "Installation id is missing"
            );
            return;
        }

        String pcName =
                json.get("pcName")
                        .asString();

        /*
         * MAC является optional metadata.
         *
         * Старые агенты продолжают присылать "mac".
         * Новые агенты смогут не передавать поле,
         * передавать null или пустую строку.
         */
        String mac =
                null;

        if (json.has("mac")
                && json.get("mac") != null
                && !json.get("mac")
                .isNull()) {

            String rawMac =
                    json.get("mac")
                            .asString()
                            .strip();

            if (!rawMac.isBlank()) {
                if (rawMac.length()
                        > MAX_MAC_ADDRESS_LENGTH) {

                    rejectRegistration(
                            session,
                            "MAC address is invalid"
                    );
                    return;
                }

                mac =
                        rawMac;
            }
        }

        UUID installationId;

        try {
            installationId =
                    UUID.fromString(
                            json.get("installationId")
                                    .asString()
                    );

        } catch (IllegalArgumentException e) {
            rejectRegistration(
                    session,
                    "Invalid installation id"
            );
            return;
        }

        String deviceName =
                readRequiredText(
                        json,
                        "deviceName",
                        MAX_DEVICE_NAME_LENGTH
                );

        String osName =
                readRequiredText(
                        json,
                        "osName",
                        MAX_OS_NAME_LENGTH
                );

        String osVersion =
                readRequiredText(
                        json,
                        "osVersion",
                        MAX_OS_VERSION_LENGTH
                );

        String agentVersion =
                readRequiredText(
                        json,
                        "agentVersion",
                        MAX_AGENT_VERSION_LENGTH
                );

        if (deviceName == null
                || osName == null
                || osVersion == null
                || agentVersion == null) {

            rejectRegistration(
                    session,
                    "Invalid device metadata"
            );
            return;
        }

        if (!json.has("protocolVersion")
                || !json.get("protocolVersion")
                .canConvertToInt()) {

            rejectRegistration(
                    session,
                    "Protocol version is missing or invalid"
            );
            return;
        }

        int protocolVersion =
                json.get("protocolVersion")
                        .asInt();

        if (protocolVersion <= 0) {
            rejectRegistration(
                    session,
                    "Protocol version is invalid"
            );
            return;
        }


        Integer screenWidth =
                null;

        Integer screenHeight =
                null;

        if (json.has("screenWidth")
                && json.has("screenHeight")) {

            screenWidth =
                    json.get("screenWidth")
                            .asInt();

            screenHeight =
                    json.get("screenHeight")
                            .asInt();

            log.debug(
                    "PC screen size received: installationId={}, width={}, height={}",
                    installationId,
                    screenWidth,
                    screenHeight
            );
        }

        if (json.has("scaleX")
                && json.has("scaleY")) {

            double scaleX =
                    json.get("scaleX")
                            .asDouble();

            double scaleY =
                    json.get("scaleY")
                            .asDouble();

            log.debug(
                    "Agent scale factors received: installationId={}, scaleX={}, scaleY={}",
                    installationId,
                    scaleX,
                    scaleY
            );
        }

        boolean webrtcUrlPresent =
                json.has(
                        "webrtcUrl"
                );

        String webrtcUrl =
                webrtcUrlPresent
                        ? json.get("webrtcUrl")
                        .asString()
                        : null;

        boolean streamNamePresent =
                json.has(
                        "streamName"
                );

        String streamName =
                streamNamePresent
                        ? json.get("streamName")
                        .asString()
                        : null;

        AgentPcRegistrationService.RegistrationResult
                registrationResult =
                agentPcRegistrationService
                        .register(
                                json,
                                new AgentPcRegistrationService
                                        .RegistrationData(
                                        installationId,
                                        pcName,
                                        mac,
                                        deviceName,
                                        osName,
                                        osVersion,
                                        agentVersion,
                                        protocolVersion,
                                        screenWidth,
                                        screenHeight,
                                        webrtcUrlPresent,
                                        webrtcUrl,
                                        streamNamePresent,
                                        streamName
                                )
                        );

        if (!registrationResult.isAccepted()) {
            rejectRegistration(
                    session,
                    registrationResult
                            .rejectionMessage()
            );
            return;
        }

        Long pcId =
                registrationResult.pcId();

        /*
         * DB transaction уже успешно завершена.
         *
         * Только теперь публикуем WebSocket-session
         * и сообщаем агенту, что регистрация завершена.
         */
        session.getAttributes().put(
                OWNER_EMAIL_ATTRIBUTE,
                registrationResult.email()
        );

        WebSocketSession previousSession =
                agentSessionRegistry.getByPcId(pcId);

        agentSessionRegistry.register(
                pcId,
                session
        );

        if (previousSession != null
                && !previousSession.getId().equals(session.getId())
                && previousSession.isOpen()) {
            try {
                previousSession.close(CloseStatus.NORMAL);
            } catch (IOException | RuntimeException ex) {
                log.warn(
                        "Unable to close replaced agent connection: pcId={}, sessionId={}",
                        pcId, previousSession.getId(), ex
                );
            }
        }

        webSocketMessageSender.send(
                session,
                new TextMessage(
                        objectMapper.createObjectNode()
                                .put("status", "registered")
                                .put("pcId", pcId)
                                .put("pcName", registrationResult.pcName())
                                .toString()
                )
        );

        // Уведомление registered отправлено первым. Следующее сообщение
        // video_control обрабатывается агентом после подтверждения регистрации.
        // Если зрители остались во время переподключения, запросим видео.
        videoStreamControlService.agentRegistered(pcId);

        log.info(
                "Agent registered: pcId={}, pcName={}, installationId={}, agentVersion={}, protocolVersion={}, email={}, authMode={}",
                pcId,
                pcName,
                installationId,
                agentVersion,
                protocolVersion,
                registrationResult.email(),
                registrationResult.authMode()
        );
    }

    public synchronized void handleHeartbeat(
            WebSocketSession session
    ) {
        Long pcId =
                agentSessionRegistry
                        .getPcIdBySession(
                                session
                        );

        if (pcId == null) {
            return;
        }

        Pc pc =
                pcRepository
                        .findById(
                                pcId
                        )
                        .orElse(null);

        if (pc == null) {
            return;
        }

        pc.setLastSeenAt(
                Instant.now()
        );

        /*
         * Heartbeat означает, что агент подключён,
         * даже если ПК находится в SOFT_SLEEP.
         */
        pc.setConnectionStatus(
                PcConnectionStatus.ONLINE
        );

        pcRepository.save(
                pc
        );

        log.debug(
                "Agent heartbeat processed: pcId={}, connectionStatus={}, powerState={}",
                pc.getId(),
                pc.getConnectionStatus(),
                pc.getPowerState()
        );
    }

    public synchronized void closeSession(
            WebSocketSession session
    ) {
        Long pcId =
                agentSessionRegistry
                        .getPcIdBySession(
                                session
                        );

        agentSessionRegistry.removeBySession(session);

        if (pcId != null) {
            Pc pc =
                    pcRepository
                            .findById(
                                    pcId
                            )
                            .orElse(null);

            if (pc != null) {
                /*
                 * Отключение WebSocket не меняет
                 * последнее известное powerState.
                 */
                pc.setConnectionStatus(
                        PcConnectionStatus.OFFLINE
                );

                pcRepository.save(
                        pc
                );

                log.info(
                        "PC set to OFFLINE: pcId={}, pcName={}",
                        pc.getId(),
                        pc.getName()
                );
            }
        }


    }

    public void revokeAgents(String email, Long pcId) {
        List<WebSocketSession> revokedSessions = new ArrayList<>();

        synchronized (this) {
            for (WebSocketSession session : agentSessionRegistry.snapshot()) {
                boolean matchesUser = email != null
                        && email.equals(
                                session.getAttributes().get(OWNER_EMAIL_ATTRIBUTE)
                        );

                boolean matchesDevice = pcId != null
                        && pcId.equals(
                                agentSessionRegistry.getPcIdBySession(session)
                        );

                if (!matchesUser && !matchesDevice) {
                    continue;
                }

                revokedSessions.add(session);

                try {
                    revocationTransaction.executeWithoutResult(
                            status -> closeSession(session)
                    );
                } catch (RuntimeException ex) {
                    log.error(
                            "Unable to update revoked agent status: sessionId={}",
                            session.getId(),
                            ex
                    );
                } finally {
                    agentSessionRegistry.removeBySession(session);
                }
            }
        }

        for (WebSocketSession session : revokedSessions) {
            try {
                if (session.isOpen()) {
                    session.close(
                            CloseStatus.POLICY_VIOLATION.withReason(
                                    "Authentication revoked"
                            )
                    );
                }
            } catch (IOException | RuntimeException ex) {
                log.warn(
                        "Unable to close revoked agent: sessionId={}",
                        session.getId(),
                        ex
                );
            }
        }

        log.info(
                "Agent authentication revocation finished: revokedAgents={}",
                revokedSessions.size()
        );
    }

    private boolean hasRequiredText(
            JsonNode json,
            String fieldName
    ) {
        return json.has(fieldName)
                && json.get(fieldName) != null
                && !json.get(fieldName)
                .isNull()
                && !json.get(fieldName)
                .asString()
                .isBlank();
    }

    private String readRequiredText(
            JsonNode json,
            String fieldName,
            int maxLength
    ) {
        if (!hasRequiredText(
                json,
                fieldName
        )) {
            return null;
        }

        String value =
                json.get(fieldName)
                        .asString()
                        .strip();

        if (value.length()
                > maxLength) {

            return null;
        }

        return value;
    }

    private void rejectRegistration(
            WebSocketSession session,
            String message
    ) throws IOException {

        webSocketMessageSender.send(
                session,
                new TextMessage(
                        "{\"error\":\""
                                + message
                                + "\"}"
                )
        );

        session.close();
    }
}
