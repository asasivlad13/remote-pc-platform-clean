package com.remote.auth.service;

import com.remote.auth.dto.DeviceCredentialResponse;
import com.remote.auth.event.DeviceAuthenticationRevokedEvent;
import com.remote.auth.model.DeviceCredentialRevokeReason;
import com.remote.auth.security.JwtUtil;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.remote.common.ServerConstants.AUTH_BEARER_PREFIX;

@Service
@RequiredArgsConstructor
public class DeviceCredentialManagementService {

    private final DeviceCredentialService deviceCredentialService;
    private final UserRepository userRepository;
    private final JwtUtil jwtUtil;
    private final AuthSessionSecurityService authSessionSecurityService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public DeviceCredentialResponse issueCredential(
            Long pcId,
            String authorization
    ) {
        User user = requireAuthenticatedUser(authorization);

        return toResponse(
                deviceCredentialService.issueCredential(
                        pcId,
                        user.getId()
                )
        );
    }

    @Transactional
    public DeviceCredentialResponse rotateCredential(
            Long pcId,
            String authorization
    ) {
        User user = requireAuthenticatedUser(authorization);

        return toResponse(
                deviceCredentialService.rotateCredential(
                        pcId,
                        user.getId()
                )
        );
    }

    @Transactional
    public void revokeCredential(
            Long pcId,
            String authorization
    ) {
        User user = requireAuthenticatedUser(authorization);

        deviceCredentialService.revokeCredential(
                pcId,
                user.getId(),
                DeviceCredentialRevokeReason.USER_REVOKED
        );

        eventPublisher.publishEvent(
                new DeviceAuthenticationRevokedEvent(pcId)
        );
    }

    private User requireAuthenticatedUser(
            String authorization
    ) {
        if (authorization == null
                || !authorization.startsWith(AUTH_BEARER_PREFIX)) {
            throw unauthorized();
        }

        String token = authorization
                .substring(AUTH_BEARER_PREFIX.length())
                .strip();

        if (!jwtUtil.validateToken(token)) {
            throw unauthorized();
        }

        String email;

        try {
            email = jwtUtil.extractUsername(token);
        } catch (RuntimeException e) {
            throw unauthorized();
        }

        if (email == null || email.isBlank()) {
            throw unauthorized();
        }

        User user = userRepository
                .findByEmailForUpdate(email)
                .orElseThrow(this::unauthorized);

        if (!user.isEnabled()
                || !user.isAccountNonLocked()
                || !user.isAccountNonExpired()
                || !user.isCredentialsNonExpired()) {
            throw unauthorized();
        }

        boolean valid = authSessionSecurityService
                .validateAndExtractEmail(token)
                .filter(user.getEmail()::equals)
                .isPresent();

        if (!valid) {
            throw unauthorized();
        }

        return user;
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid or expired authentication"
        );
    }

    private DeviceCredentialResponse toResponse(
            DeviceCredentialService.IssuedDeviceCredential issued
    ) {
        return new DeviceCredentialResponse(
                issued.credential(),
                issued.version(),
                issued.issuedAt()
        );
    }
}
