package com.remote.auth.service;

import com.remote.auth.event.UserAuthenticationRevokedEvent;
import com.remote.auth.model.AuthSession;
import com.remote.auth.model.AuthSessionRevokeReason;
import com.remote.auth.repository.AuthSessionRepository;
import com.remote.auth.security.JwtUtil;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthSessionSecurityService {

    private final AuthSessionRepository sessionRepository;
    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;

    public AuthSessionSecurityService(
            AuthSessionRepository sessionRepository,
            JwtUtil jwtUtil,
            UserRepository userRepository,
            ApplicationEventPublisher eventPublisher
    ) {
        this.sessionRepository =
                sessionRepository;

        this.jwtUtil =
                jwtUtil;

        this.userRepository =
                userRepository;

        this.eventPublisher =
                eventPublisher;
    }

    /*
     * Проверяет как legacy JWT, так и новый session access JWT.
     *
     * Legacy JWT не содержит token_type/sid и временно
     * принимается ради совместимости старого frontend и агента.
     *
     * Для session access JWT дополнительно проверяется
     * серверная auth_session.
     */
    @Transactional(readOnly = true)
    public Optional<String> validateAndExtractEmail(
            String rawToken
    ) {
        if (rawToken == null
                || rawToken.isBlank()) {

            return Optional.empty();
        }

        String token =
                rawToken.strip();

        if (!jwtUtil.validateToken(token)) {
            return Optional.empty();
        }

        String email;
        String tokenType;

        try {
            email =
                    jwtUtil.extractUsername(
                            token
                    );

            tokenType =
                    jwtUtil.extractTokenType(
                            token
                    );

        } catch (RuntimeException e) {
            return Optional.empty();
        }

        if (email == null
                || email.isBlank()) {

            return Optional.empty();
        }

        /*
         * Legacy JWT.
         */
        if (tokenType == null) {
            return userRepository
                    .findByEmail(email)
                    .filter(User::isEnabled)
                    .filter(user -> jwtUtil.matchesPasswordVersion(
                            token,
                            user.getPasswordChangedAt()
                    ))
                    .map(User::getEmail);
        }

        /*
         * Любой неизвестный тип JWT отклоняется.
         */
        if (!JwtUtil.SESSION_ACCESS_TOKEN_TYPE
                .equals(tokenType)) {

            return Optional.empty();
        }

        UUID sessionId;

        try {
            sessionId =
                    jwtUtil.extractSessionId(
                            token
                    );

        } catch (RuntimeException e) {
            return Optional.empty();
        }

        AuthSession session =
                sessionRepository
                        .findById(
                                sessionId
                        )
                        .orElse(null);

        if (session == null
                || session.getRevokedAt() != null
                || session.getExpiresAt() == null
                || !Instant.now().isBefore(
                session.getExpiresAt()
        )) {
            return Optional.empty();
        }

        User sessionUser =
                session.getUser();

        if (sessionUser == null
                || !sessionUser.isEnabled()
                || sessionUser.getEmail() == null
                || !email.equals(
                sessionUser.getEmail()
        )) {
            return Optional.empty();
        }

        return Optional.of(
                email
        );
    }

    @Transactional
    public void revokeAllForUser(
            User user,
            AuthSessionRevokeReason reason,
            Instant revokedAt
    ) {
        if (user == null
                || user.getId() == null) {

            throw new IllegalArgumentException(
                    "Persisted user is required for auth session revocation"
            );
        }

        if (reason == null) {
            throw new IllegalArgumentException(
                    "Auth session revoke reason is required"
            );
        }

        Instant effectiveRevokedAt =
                revokedAt != null
                        ? revokedAt
                        : Instant.now();

        sessionRepository.revokeAllActiveForUser(
                user.getId(),
                reason,
                effectiveRevokedAt
        );

        eventPublisher.publishEvent(
                new UserAuthenticationRevokedEvent(user.getEmail())
        );
    }
}
