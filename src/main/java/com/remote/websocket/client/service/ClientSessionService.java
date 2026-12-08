package com.remote.websocket.client.service;

import com.remote.auth.service.AuthSessionSecurityService;
import com.remote.core.model.User;
import com.remote.pc.model.Pc;
import com.remote.remoteaccess.model.RemoteSession;
import com.remote.remoteaccess.repository.RemoteSessionRepository;
import com.remote.websocket.agent.AgentWebSocketHandler;
import com.remote.websocket.common.WebSocketMessageSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.concurrent.ConcurrentHashMap;


@Slf4j
@Service
public class ClientSessionService {

    private static final String UNKNOWN_USER = "unknown";

    private final RemoteSessionRepository remoteSessionRepository;
    private final AgentWebSocketHandler agentWebSocketHandler;
    private final VideoStreamControlService videoStreamControlService;
    private final WebSocketMessageSender webSocketMessageSender;
    private final WatchAuthorizationService watchAuthorizationService;
    private final AuthSessionSecurityService authSecurity;

    private final Map<String, Long> remoteSessionIds =
            new ConcurrentHashMap<>();

    private final Map<String, Long> sessionPcIds =
            new ConcurrentHashMap<>();

    // Trusted education session ID returned by WatchAuthorizationService.
    private final Map<String, Long> sessionEducationIds = new ConcurrentHashMap<>();
    private final Map<String, Long> sessionSupportIds = new ConcurrentHashMap<>();

    private final Map<String, WatchSessionAuthorization> sessionAuthorizations = new ConcurrentHashMap<>();

    private final Map<String, String> sessionProfiles =
            new ConcurrentHashMap<>();

    private final Map<String, String> sessionUsernames =
            new ConcurrentHashMap<>();

    private final Map<String, Double> fpsSum =
            new ConcurrentHashMap<>();

    private final Map<String, Double> latencySum =
            new ConcurrentHashMap<>();

    private final Map<String, Integer> metricsCount =
            new ConcurrentHashMap<>();

    public ClientSessionService(
            RemoteSessionRepository remoteSessionRepository,
            @Lazy AgentWebSocketHandler agentWebSocketHandler,
            VideoStreamControlService videoStreamControlService,
            WebSocketMessageSender webSocketMessageSender,
            WatchAuthorizationService watchAuthorizationService,
            AuthSessionSecurityService authSecurity
    ) {
        this.watchAuthorizationService =
                watchAuthorizationService;

        this.authSecurity = authSecurity;

        this.remoteSessionRepository =
                remoteSessionRepository;

        this.agentWebSocketHandler =
                agentWebSocketHandler;

        this.videoStreamControlService =
                videoStreamControlService;

        this.webSocketMessageSender =
                webSocketMessageSender;
    }

    public synchronized void handleWatch(
            WebSocketSession session,
            JsonNode json,
            String profile
    ) throws IOException {
        // Любой новый watch инвалидирует старый доступ,
        // включая случай отказа в новом запросе.
        closeSession(session);

        var authorized = watchAuthorizationService.authorize(json, profile);
        if (authorized.isEmpty()) {
            webSocketMessageSender.send(
                    session,
                    new TextMessage(
                            "{\"type\":\"watch_denied\","
                                    + "\"message\":\"Доступ к компьютеру запрещён\"}"
                    )
            );
            return;
        }

        var access = authorized.get();
        Pc pc = access.pc();
        Long pcId = pc.getId();
        String username = access.user().getEmail();

        String clientIp = extractClientIp(session);
        String clientInfo = extractClientInfo(json);
        String mode = json.has("mode") && !json.get("mode").isNull()
                ? json.get("mode").asString("Control")
                : "Control";

        RemoteSession remoteSession = createRemoteSession(
                pc, access.user(), profile, mode, clientIp, clientInfo
        );
        RemoteSession saved = remoteSessionRepository.save(remoteSession);

        remoteSessionIds.put(session.getId(), saved.getId());
        sessionAuthorizations.put(
                session.getId(),
                new WatchSessionAuthorization(
                        access.authSessionId(),
                        access.expiresAt()
                )
        );
        sessionPcIds.put(session.getId(), pcId);
        if (access.educationSessionId() != null) {
            sessionEducationIds.put(session.getId(), access.educationSessionId());
        }
        if (access.supportSessionId() != null) {
            sessionSupportIds.put(session.getId(), access.supportSessionId());
        }
        sessionUsernames.put(session.getId(), username);
        sessionProfiles.put(session.getId(), profile);
        fpsSum.put(session.getId(), 0.0);
        latencySum.put(session.getId(), 0.0);
        metricsCount.put(session.getId(), 0);

        // Зритель регистрируется только после успешной авторизации.
        videoStreamControlService.viewerJoined(pcId, session);

        String notificationMessage =
                "К вашему ПК \"" + pc.getName() + "\" подключился: "
                        + username + " | Сценарий: " + profile
                        + " | IP: " + clientIp
                        + " | Устройство: " + clientInfo;

        agentWebSocketHandler.sendNotificationToAgent(
                pcId, notificationMessage
        );

        log.info(
                "Remote session started: remoteSessionId={}, sessionId={}, username={}, pcId={}, profile={}",
                saved.getId(), saved.getSessionId(), username, pcId, profile
        );

        webSocketMessageSender.send(
                session,
                new TextMessage(
                        "{\"type\":\"watch_accepted\",\"pcId\":" + pcId
                                + ",\"authExpiresAt\":" + access.expiresAt().toEpochMilli()
                                + "}"
                )
        );

    }

    public synchronized Optional<Instant> renewAuthorization(
            WebSocketSession session,
            String token
    ) {
        String sessionId = session.getId();

        WatchSessionAuthorization current =
                sessionAuthorizations.get(sessionId);

        Long pcId = sessionPcIds.get(sessionId);

        if (!session.isOpen()
                || current == null
                || !isWatchingPc(sessionId, pcId)) {
            return Optional.empty();
        }

        var validated = authSecurity.validateSessionAccess(token);

        if (validated.isEmpty()) {
            return Optional.empty();
        }

        var access = validated.get();
        Instant now = Instant.now();

        if (!session.isOpen()
                || !now.isBefore(current.expiresAt())
                || !now.isBefore(access.expiresAt())
                || !current.authSessionId().equals(access.sessionId())
                || !access.email().equals(sessionUsernames.get(sessionId))) {
            return Optional.empty();
        }

        sessionAuthorizations.put(
                sessionId,
                new WatchSessionAuthorization(
                        current.authSessionId(),
                        access.expiresAt()
                )
        );

        return Optional.of(access.expiresAt());
    }

    public void handleMetrics(
            WebSocketSession session,
            JsonNode json
    ) {
        Long remoteSessionId =
                remoteSessionIds.get(
                        session.getId()
                );

        if (remoteSessionId == null) {
            return;
        }

        if (!isWatchingPc(
                session.getId(),
                sessionPcIds.get(session.getId())
        )) {
            return;
        }

        double fps =
                json.has("fps")
                        ? json.get("fps")
                        .asDouble(0.0)
                        : 0.0;

        double latency =
                json.has("latency")
                        ? json.get("latency")
                        .asDouble(0.0)
                        : 0.0;

        String mode =
                json.has("mode")
                        ? json.get("mode")
                        .asString("Control")
                        : "Control";

        fpsSum.merge(
                session.getId(),
                fps,
                Double::sum
        );

        latencySum.merge(
                session.getId(),
                latency,
                Double::sum
        );

        metricsCount.merge(
                session.getId(),
                1,
                Integer::sum
        );

        int count =
                metricsCount.getOrDefault(
                        session.getId(),
                        0
                );

        if (count <= 0) {
            return;
        }

        double avgFps =
                fpsSum.getOrDefault(
                        session.getId(),
                        0.0
                ) / count;

        double avgLatency =
                latencySum.getOrDefault(
                        session.getId(),
                        0.0
                ) / count;

        remoteSessionRepository
                .findById(
                        remoteSessionId
                )
                .ifPresent(
                        remoteSession -> {
                            remoteSession.setAvgFps(
                                    round(avgFps)
                            );

                            remoteSession.setAvgLatency(
                                    round(avgLatency)
                            );

                            remoteSession.setMode(
                                    mode
                            );

                            remoteSessionRepository.save(
                                    remoteSession
                            );
                        }
                );
    }

    public synchronized void closeSession(
            WebSocketSession session
    ) {
        Long remoteSessionId =
                remoteSessionIds.remove(
                        session.getId()
                );

        sessionAuthorizations.remove(session.getId());
        sessionPcIds.remove(session.getId());
        sessionEducationIds.remove(session.getId());
        sessionSupportIds.remove(session.getId());

        sessionProfiles.remove(
                session.getId()
        );

        sessionUsernames.remove(
                session.getId()
        );

        fpsSum.remove(
                session.getId()
        );

        latencySum.remove(
                session.getId()
        );

        metricsCount.remove(
                session.getId()
        );

        videoStreamControlService.viewerDisconnected(session);

        if (remoteSessionId == null) {
            return;
        }

        remoteSessionRepository
                .findById(
                        remoteSessionId
                )
                .ifPresent(
                        remoteSession -> {
                            Instant endedAt =
                                    Instant.now();

                            remoteSession.setEndedAt(
                                    endedAt
                            );

                            if (remoteSession.getStartedAt()
                                    != null) {

                                long seconds =
                                        Duration.between(
                                                remoteSession.getStartedAt(),
                                                endedAt
                                        ).getSeconds();

                                remoteSession.setDurationSeconds(
                                        safeDurationSeconds(
                                                seconds
                                        )
                                );
                            }

                            remoteSessionRepository.save(
                                    remoteSession
                            );

                            log.info(
                                    "Remote session closed: remoteSessionId={}, sessionId={}, durationSeconds={}",
                                    remoteSession.getId(),
                                    remoteSession.getSessionId(),
                                    remoteSession.getDurationSeconds()
                            );
                        }
                );
    }

    public record WatchContext(
            String profile,
            String username,
            Long educationSessionId,
            Long supportSessionId
    ) {
    }

    public synchronized WatchContext getWatchContext(String sessionId, Long pcId) {
        if (!isWatchingPc(sessionId, pcId)) {
            return null;
        }

        String profile = sessionProfiles.get(sessionId);
        String username = sessionUsernames.get(sessionId);

        if (profile == null || username == null) {
            return null;
        }

        return new WatchContext(
                profile,
                username,
                sessionEducationIds.get(sessionId),
                sessionSupportIds.get(sessionId)
        );
    }

    public String getProfile(
            String sessionId
    ) {
        return sessionProfiles.get(sessionId);
    }

    public String getUsername(
            String sessionId
    ) {
        return sessionUsernames
                .getOrDefault(
                        sessionId,
                        UNKNOWN_USER
                );
    }

    // Для последующей защиты команд, настроек и файлов.
    // Пока WebSocketClientHandler должен вызывать эту проверку отдельно.
    public boolean isWatchingPc(String sessionId, Long pcId) {
        WatchSessionAuthorization authorization =
                sessionAuthorizations.get(sessionId);

        return authorization != null
                && Instant.now().isBefore(authorization.expiresAt())
                && pcId != null
                && pcId.equals(sessionPcIds.get(sessionId));
    }

    /** True only for a watch authenticated against this exact education session. */
    public boolean isWatchingEducationSession(String sessionId, Long educationSessionId) {
        return educationSessionId != null
                && educationSessionId.equals(sessionEducationIds.get(sessionId));
    }

    /**
     * Revoke only a viewer whose currently active watch belongs to this education session.
     * Synchronizes with handleWatch to avoid revoking a newly replaced watch.
     */
    public synchronized int revokeEducationViewers(
            Long educationSessionId,
            Long pcId,
            String viewerUsername,
            ClientViewerRegistry viewerRegistry,
            Consumer<WebSocketSession> closeSignalling
    ) {
        int revoked = 0;

        for (WebSocketSession viewer : viewerRegistry.getViewers(pcId)) {
            if (revokeEducationViewer(
                    viewer,
                    educationSessionId,
                    viewerUsername,
                    closeSignalling
            )) {
                revoked++;
            }
        }

        return revoked;
    }

    private boolean revokeEducationViewer(
            WebSocketSession viewer,
            Long educationSessionId,
            String viewerUsername,
            Consumer<WebSocketSession> closeSignalling
    ) {
        if (viewer == null || educationSessionId == null || closeSignalling == null
                || !isWatchingEducationSession(viewer.getId(), educationSessionId)
                || (viewerUsername != null
                    && !viewerUsername.equals(sessionUsernames.get(viewer.getId())))) {
            return false;
        }

        sessionPcIds.remove(viewer.getId());

        try {
            closeSignalling.accept(viewer);
        } catch (RuntimeException ex) {
            log.warn("Unable to close signalling for revoked education viewer: sessionId={}",
                    viewer.getId(), ex);
        }

        try {
            closeSession(viewer);
        } catch (RuntimeException ex) {
            log.error("Unable to close education session history: sessionId={}",
                    viewer.getId(), ex);
        }
        if (viewer.isOpen()) {
            try {
                webSocketMessageSender.send(viewer,
                        new TextMessage("{\"type\":\"watch_revoked\","
                                + "\"message\":\"Доступ к учебной сессии отозван\"}"));
            } catch (IOException | RuntimeException ex) {
                log.debug("Unable to notify revoked viewer: sessionId={}", viewer.getId(), ex);
            }
        }
        return true;
    }

    public synchronized int revokeSupportViewers(
            Long supportSessionId,
            Long pcId,
            ClientViewerRegistry viewerRegistry,
            Consumer<WebSocketSession> closeSignalling
    ) {
        int revoked = 0;

        for (WebSocketSession viewer : viewerRegistry.getViewers(pcId)) {
            if (!supportSessionId.equals(sessionSupportIds.get(viewer.getId()))) {
                continue;
            }

            sessionPcIds.remove(viewer.getId());

            try {
                closeSignalling.accept(viewer);
            } catch (RuntimeException ex) {
                log.warn("Unable to close support signalling: sessionId={}",
                        viewer.getId(), ex);
            }

            try {
                closeSession(viewer);
            } catch (RuntimeException ex) {
                log.error("Unable to close support session history: sessionId={}",
                        viewer.getId(), ex);
            }

            if (viewer.isOpen()) {
                try {
                    webSocketMessageSender.send(viewer,
                            new TextMessage("{\"type\":\"watch_revoked\","
                                    + "\"message\":\"Клиент отключил демонстрацию экрана\"}"));
                } catch (IOException | RuntimeException ex) {
                    log.debug("Unable to notify support viewer: sessionId={}",
                            viewer.getId(), ex);
                }
            }

            revoked++;
        }

        return revoked;
    }

    public synchronized Set<WebSocketSession> revokeUserViewers(
            String email,
            ClientViewerRegistry viewerRegistry,
            Consumer<WebSocketSession> closeSignalling
    ) {
        return revokeViewers(
                sessionId -> email.equals(sessionUsernames.get(sessionId)),
                viewerRegistry,
                closeSignalling
        );
    }

    public synchronized Set<WebSocketSession> revokeAuthSessionViewers(
            UUID authSessionId,
            ClientViewerRegistry viewerRegistry,
            Consumer<WebSocketSession> closeSignalling
    ) {
        return revokeViewers(
                sessionId -> {
                    WatchSessionAuthorization authorization =
                            sessionAuthorizations.get(sessionId);

                    return authorization != null
                            && authSessionId.equals(authorization.authSessionId());
                },
                viewerRegistry,
                closeSignalling
        );
    }

    public synchronized Set<WebSocketSession> revokeExpiredViewers(
            ClientViewerRegistry viewerRegistry,
            Consumer<WebSocketSession> closeSignalling
    ) {
        Instant now = Instant.now();

        return revokeViewers(
                sessionId -> {
                    WatchSessionAuthorization authorization =
                            sessionAuthorizations.get(sessionId);

                    return authorization == null
                            || !now.isBefore(authorization.expiresAt());
                },
                viewerRegistry,
                closeSignalling
        );
    }

    private Set<WebSocketSession> revokeViewers(
            Predicate<String> matches,
            ClientViewerRegistry viewerRegistry,
            Consumer<WebSocketSession> closeSignalling
    ) {
        Set<WebSocketSession> revokedViewers = new HashSet<>();

        for (Long pcId : Set.copyOf(sessionPcIds.values())) {
            for (WebSocketSession viewer : viewerRegistry.getViewers(pcId)) {
                if (!matches.test(viewer.getId())) {
                    continue;
                }

                sessionPcIds.remove(viewer.getId());
                revokedViewers.add(viewer);

                try {
                    closeSignalling.accept(viewer);
                } catch (RuntimeException ex) {
                    log.warn(
                            "Unable to close revoked user signalling: sessionId={}",
                            viewer.getId(),
                            ex
                    );
                }

                try {
                    closeSession(viewer);
                } catch (RuntimeException ex) {
                    log.error(
                            "Unable to finalize revoked user session: sessionId={}",
                            viewer.getId(),
                            ex
                    );
                }

                if (viewer.isOpen()) {
                    try {
                        webSocketMessageSender.send(
                                viewer,
                                new TextMessage(
                                        "{\"type\":\"watch_revoked\","
                                                + "\"message\":\"Требуется повторная авторизация\"}"
                                )
                        );
                    } catch (IOException | RuntimeException ex) {
                        log.debug(
                                "Unable to notify revoked user: sessionId={}",
                                viewer.getId(),
                                ex
                        );
                    }
                }
            }
        }

        return Set.copyOf(revokedViewers);
    }

    private RemoteSession createRemoteSession(
            Pc pc,
            User user,
            String profile,
            String mode,
            String clientIp,
            String clientInfo
    ) {
        RemoteSession remoteSession = new RemoteSession();
        remoteSession.setPc(pc);
        remoteSession.setPcName(pc.getName());
        remoteSession.setProfile(profile);
        remoteSession.setMode(normalizeMode(mode));
        remoteSession.setClientIp(clientIp);
        remoteSession.setClientInfo(clientInfo);
        remoteSession.setAvgFps(0.0);
        remoteSession.setAvgLatency(0.0);
        remoteSession.setFilesSent(0);
        remoteSession.setUserEmail(user.getEmail());
        remoteSession.setUser(user);
        return remoteSession;
    }

    private String extractClientIp(
            WebSocketSession session
    ) {
        InetSocketAddress address =
                session.getRemoteAddress();

        if (address == null
                || address.getAddress() == null) {

            return "unknown";
        }

        return address.getAddress()
                .getHostAddress();
    }

    private String extractClientInfo(
            JsonNode json
    ) {
        String platform =
                json.has("platform")
                        ? json.get("platform")
                        .asString()
                        : "unknown platform";

        String browser =
                json.has("browser")
                        ? json.get("browser")
                        .asString()
                        : "unknown browser";

        return platform
                + ", "
                + browser;
    }

    private String normalizeMode(
            String mode
    ) {
        if (mode == null
                || mode.isBlank()) {

            return "Control";
        }

        return mode;
    }

    private int safeDurationSeconds(
            long seconds
    ) {
        long normalizedSeconds =
                Math.max(
                        seconds,
                        0
                );

        return normalizedSeconds
                > Integer.MAX_VALUE
                ? Integer.MAX_VALUE
                : (int) normalizedSeconds;
    }

    private record WatchSessionAuthorization(
            UUID authSessionId,
            Instant expiresAt
    ) {
    }

    private double round(
            double value
    ) {
        return Math.round(
                value * 10.0
        ) / 10.0;
    }
}
