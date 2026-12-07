package com.remote.websocket.client.service;

import com.remote.auth.event.UserAuthenticationRevokedEvent;
import com.remote.auth.event.AuthSessionRevokedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Set;

/** Revokes authorized student watches only after their education session commits as finished. */
@Slf4j
@Service
public class ActiveWatchRevocationService {

    private final ClientViewerRegistry viewerRegistry;
    private final ClientSessionService clientSessionService;
    private final WebRtcSignallingService webRtcSignallingService;

    public ActiveWatchRevocationService(
            ClientViewerRegistry viewerRegistry,
            ClientSessionService clientSessionService,
            WebRtcSignallingService webRtcSignallingService
    ) {
        this.viewerRegistry = viewerRegistry;
        this.clientSessionService = clientSessionService;
        this.webRtcSignallingService = webRtcSignallingService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onUserAuthenticationRevoked(
            UserAuthenticationRevokedEvent event
    ) {
        var viewers = clientSessionService.revokeUserViewers(
                event.email(),
                viewerRegistry,
                webRtcSignallingService::closeForViewer
        );

        closeRevokedViewers(viewers);

        log.info(
                "User authentication revocation finished: revokedViewers={}",
                viewers.size()
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onAuthSessionRevoked(AuthSessionRevokedEvent event) {
        var viewers = clientSessionService.revokeAuthSessionViewers(
                event.sessionId(),
                viewerRegistry,
                webRtcSignallingService::closeForViewer
        );

        closeRevokedViewers(viewers);

        log.info(
                "Auth session revocation finished: revokedViewers={}",
                viewers.size()
        );
    }

    @Scheduled(fixedDelay = 1000)
    public void revokeExpiredAuthorizations() {
        var viewers = clientSessionService.revokeExpiredViewers(
                viewerRegistry,
                webRtcSignallingService::closeForViewer
        );

        closeRevokedViewers(viewers);

        if (!viewers.isEmpty()) {
            log.info(
                    "Expired WebSocket authorizations revoked: viewers={}",
                    viewers.size()
            );
        }
    }

    private void closeRevokedViewers(Set<WebSocketSession> viewers) {
        for (WebSocketSession viewer : viewers) {
            try {
                if (viewer.isOpen()) {
                    viewer.close(CloseStatus.POLICY_VIOLATION);
                }
            } catch (IOException | RuntimeException ex) {
                log.warn(
                        "Unable to close revoked WebSocket: sessionId={}",
                        viewer.getId(),
                        ex
                );
            }
        }

    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onSupportWatchRevoked(SupportWatchRevokedEvent event) {
        int revoked = clientSessionService.revokeSupportViewers(
                event.supportSessionId(),
                event.pcId(),
                viewerRegistry,
                webRtcSignallingService::closeForViewer
        );

        log.info("Support watch revocation finished: supportSessionId={}, revoked={}",
                event.supportSessionId(), revoked);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onEducationSessionFinished(EducationWatchRevokedEvent event) {
        if (event == null || event.educationSessionId() == null || event.pcId() == null) {
            return;
        }
        int revoked = 0;
        for (WebSocketSession viewer : viewerRegistry.getViewers(event.pcId())) {
            try {
                if (clientSessionService.revokeEducationViewer(
                        viewer,
                        event.educationSessionId(),
                        webRtcSignallingService::closeForViewer)) {
                    revoked++;
                }
            } catch (RuntimeException ex) {
                log.error("Failed to revoke education viewer: educationSessionId={}, viewerId={}",
                        event.educationSessionId(), viewer.getId(), ex);
            }
        }
        log.info("Education watch revocation finished: educationSessionId={}, revoked={}",
                event.educationSessionId(), revoked);
    }
}
