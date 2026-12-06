package com.remote.websocket.agent.service;

import com.remote.auth.event.DeviceAuthenticationRevokedEvent;
import com.remote.auth.event.UserAuthenticationRevokedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Service
@RequiredArgsConstructor
public class ActiveAgentRevocationService {

    private final AgentSessionService agentSessionService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserAuthenticationRevoked(
            UserAuthenticationRevokedEvent event
    ) {
        agentSessionService.revokeAgents(
                event.email(),
                null
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDeviceAuthenticationRevoked(
            DeviceAuthenticationRevokedEvent event
    ) {
        agentSessionService.revokeAgents(
                null,
                event.pcId()
        );
    }
}
