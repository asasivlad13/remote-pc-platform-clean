package com.remote.auth.service;

import com.remote.auth.model.EmailVerificationToken;
import com.remote.auth.repository.EmailVerificationTokenRepository;
import com.remote.core.model.AccountStatus;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Slf4j
@Service
public class EmailVerificationService {

    private static final Duration TOKEN_LIFETIME =
            Duration.ofMinutes(30);

    private static final Duration RESEND_INTERVAL = Duration.ofSeconds(60);

    private final EmailVerificationTokenRepository tokenRepository;
    private final UserRepository userRepository;
    private final SecureTokenService secureTokenService;
    private final AuthMailService authMailService;

    private final BCryptPasswordEncoder encoder =
            new BCryptPasswordEncoder();

    public EmailVerificationService(
            EmailVerificationTokenRepository tokenRepository,
            UserRepository userRepository,
            SecureTokenService secureTokenService,
            AuthMailService authMailService
    ) {
        this.tokenRepository =
                tokenRepository;

        this.userRepository =
                userRepository;

        this.secureTokenService =
                secureTokenService;

        this.authMailService = authMailService;
    }

    @Transactional
    public String createToken(
            User user
    ) {
        if (user == null
                || user.getId() == null) {

            throw new IllegalArgumentException(
                    "User must be persisted before email verification token creation"
            );
        }

        if (user.getStatus()
                == AccountStatus.ACTIVE) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Email is already verified"
            );
        }

        revokeExistingTokens(
                user
        );

        String rawToken =
                secureTokenService
                        .generateToken();

        EmailVerificationToken token =
                new EmailVerificationToken();

        token.setUser(user);

        token.setTokenHash(
                secureTokenService
                        .hashToken(
                                rawToken
                        )
        );

        token.setExpiresAt(
                Instant.now()
                        .plus(
                                TOKEN_LIFETIME
                        )
        );

        tokenRepository.save(
                token
        );

        return rawToken;
    }

    @Transactional
    public void resend(String email) {
        User user = userRepository
                .findByEmailForUpdate(email)
                .orElse(null);

        if (user == null
                || user.getStatus() != AccountStatus.EMAIL_NOT_VERIFIED) {
            return;
        }

        Instant cutoff = Instant.now().minus(RESEND_INTERVAL);

        if (tokenRepository.existsByUserAndCreatedAtAfter(user, cutoff)) {
            return;
        }

        String token = createToken(user);

        try {
            authMailService.sendVerificationEmail(email, token);
        } catch (ResponseStatusException e) {
            TransactionAspectSupport.currentTransactionStatus()
                    .setRollbackOnly();

            log.warn("Verification email delivery failed");
        }
    }

    @Transactional
    public void verify(
            String rawToken,
            String password
    ) {
        if (rawToken == null
                || rawToken.isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Verification token is required"
            );
        }

        String tokenHash =
                secureTokenService
                        .hashToken(
                                rawToken.strip()
                        );

        Long userId = tokenRepository
                .findUserIdByTokenHash(tokenHash)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid verification token"
                ));

        User user = userRepository
                .findByIdForUpdate(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid verification token"
                ));

        EmailVerificationToken token =
                tokenRepository
                        .findByTokenHashForUpdate(
                                tokenHash
                        )
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "Invalid verification token"
                                        )
                        );

        Instant now =
                Instant.now();

        if (token.getUsedAt() != null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Verification token has already been used"
            );
        }

        if (token.getRevokedAt() != null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Verification token has been revoked"
            );
        }

        if (!now.isBefore(
                token.getExpiresAt()
        )) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Verification token has expired"
            );
        }


        if (user.getStatus() != AccountStatus.EMAIL_NOT_VERIFIED) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Account cannot be activated"
            );
        }

        if (password.getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(password, user.getPassword())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid verification password"
            );
        }

        user.setStatus(
                AccountStatus.ACTIVE
        );

        user.setEmailVerifiedAt(
                now
        );

        token.setUsedAt(
                now
        );

        userRepository.save(
                user
        );

        tokenRepository.save(
                token
        );

        revokeOtherTokens(
                user,
                token,
                now
        );
    }

    private void revokeExistingTokens(
            User user
    ) {
        Instant now =
                Instant.now();

        List<EmailVerificationToken> tokens =
                tokenRepository
                        .findByUserAndUsedAtIsNullAndRevokedAtIsNull(
                                user
                        );

        for (EmailVerificationToken token : tokens) {
            token.setRevokedAt(
                    now
            );
        }

        if (!tokens.isEmpty()) {
            tokenRepository.saveAll(
                    tokens
            );
        }
    }

    private void revokeOtherTokens(
            User user,
            EmailVerificationToken usedToken,
            Instant now
    ) {
        List<EmailVerificationToken> tokens =
                tokenRepository
                        .findByUserAndUsedAtIsNullAndRevokedAtIsNull(
                                user
                        );

        for (EmailVerificationToken token : tokens) {
            if (!token.getId()
                    .equals(
                            usedToken.getId()
                    )) {

                token.setRevokedAt(
                        now
                );
            }
        }

        if (!tokens.isEmpty()) {
            tokenRepository.saveAll(
                    tokens
            );
        }
    }
}