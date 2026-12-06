package com.remote.auth.service;

import com.remote.auth.dto.AuthMessageResponse;
import com.remote.auth.dto.AuthTokenResponse;
import com.remote.auth.dto.ChangePasswordRequest;
import com.remote.auth.dto.LoginRequest;
import com.remote.auth.dto.RegisterRequest;
import com.remote.auth.dto.ResendVerificationRequest;
import com.remote.auth.dto.VerifyEmailRequest;
import com.remote.auth.model.AuthSessionRevokeReason;
import com.remote.auth.security.JwtUtil;
import com.remote.core.model.AccountStatus;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Locale;

import static com.remote.common.ServerConstants.AUTH_BEARER_PREFIX;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final JwtUtil jwtUtil;
    private final LoginAttemptService loginAttemptService;
    private final EmailVerificationService emailVerificationService;
    private final AuthMailService authMailService;
    private final PasswordPolicyService passwordPolicyService;
    private final AuthSessionSecurityService authSessionSecurityService;
    private final DeviceCredentialService deviceCredentialService;

    private final BCryptPasswordEncoder encoder =
            new BCryptPasswordEncoder();

    public AuthService(
            UserRepository userRepository,
            JwtUtil jwtUtil,
            LoginAttemptService loginAttemptService,
            EmailVerificationService emailVerificationService,
            AuthMailService authMailService,
            PasswordPolicyService passwordPolicyService,
            DeviceCredentialService deviceCredentialService,
            AuthSessionSecurityService authSessionSecurityService
    ) {
        this.userRepository =
                userRepository;

        this.jwtUtil =
                jwtUtil;

        this.loginAttemptService =
                loginAttemptService;

        this.emailVerificationService =
                emailVerificationService;

        this.authMailService = authMailService;

        this.passwordPolicyService =
                passwordPolicyService;

        this.authSessionSecurityService =
                authSessionSecurityService;

        this.deviceCredentialService =
                deviceCredentialService;
    }

    @Transactional
    public AuthMessageResponse register(
            RegisterRequest request,
            String ipAddress
    ) {
        checkIpNotBlocked(
                ipAddress,
                "Too many attempts. Try again later."
        );

        String email =
                normalizeEmail(
                        request.email()
                );

        String displayName =
                normalizeDisplayName(
                        request.displayName()
                );

        passwordPolicyService
                .validateRegistrationPassword(
                        email,
                        request.password(),
                        request.confirmPassword()
                );

        if (userRepository.existsByEmail(email)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Email already exists"
            );
        }

        User user =
                new User();

        /*
         * Временный compatibility-мост.
         *
         * Пока остальной backend использует username,
         * туда записывается тот же нормализованный email.
         */
        user.setUsername(
                email
        );

        user.setEmail(
                email
        );

        user.setDisplayName(
                displayName
        );

        user.setPassword(
                encoder.encode(
                        request.password()
                )
        );

        user.setStatus(
                AccountStatus.EMAIL_NOT_VERIFIED
        );

        user.setPasswordChangedAt(
                Instant.now()
        );

        User savedUser =
                userRepository.save(
                        user
                );

        String verificationToken =
                emailVerificationService
                        .createToken(
                                savedUser
                        );

        authMailService.sendVerificationEmail(
                email,
                verificationToken
        );

        return new AuthMessageResponse(
                "User registered successfully. Email verification required."
        );
    }

    public AuthMessageResponse resendVerification(
            ResendVerificationRequest request
    ) {
        emailVerificationService.resend(
                normalizeEmail(request.email())
        );

        return new AuthMessageResponse(
                "If email verification is required, a confirmation email has been requested."
        );
    }

    @Transactional
    public AuthMessageResponse verifyEmail(
            VerifyEmailRequest request
    ) {
        emailVerificationService.verify(
                request.token(),
                request.password()
        );

        return new AuthMessageResponse(
                "Email verified successfully"
        );
    }

    @Transactional(
            noRollbackFor = ResponseStatusException.class
    )
    public AuthTokenResponse login(
            LoginRequest request,
            String ipAddress
    ) {
        User user =
                authenticateCredentials(
                        request,
                        ipAddress
                );

        String token =
                jwtUtil.generateToken(
                        user.getEmail(),
                        user.getPasswordChangedAt()
                );

        return new AuthTokenResponse(
                token
        );
    }

    @Transactional(
            noRollbackFor = ResponseStatusException.class
    )
    public User authenticateCredentials(
            LoginRequest request,
            String ipAddress
    ) {
        checkIpNotBlocked(
                ipAddress,
                "Too many failed attempts. Try again in 15 minutes."
        );

        String email =
                normalizeEmail(
                        request.identifier()
                );

        User user =
                userRepository
                        .findByEmailForUpdate(
                                email
                        )
                        .orElse(null);

        if (user == null
                || !encoder.matches(
                request.password(),
                user.getPassword()
        )) {
            loginAttemptService
                    .registerFailedAttempt(
                            ipAddress
                    );

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid credentials"
            );
        }

        checkAccountCanLogin(
                user
        );

        loginAttemptService
                .clearFailures(
                        ipAddress
                );

        return user;
    }

    @Transactional
    public AuthMessageResponse changePassword(
            String authHeader,
            ChangePasswordRequest request
    ) {
        String email =
                extractEmailFromAuthHeader(
                        authHeader
                );

        User user =
                userRepository
                        .findByEmailForUpdate(
                                email
                        )
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "User not found"
                                        )
                        );

        if (!encoder.matches(
                request.oldPassword(),
                user.getPassword()
        )) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Old password is incorrect"
            );
        }

        passwordPolicyService
                .validatePasswordStrength(
                        email,
                        request.newPassword()
                );

        Instant now =
                Instant.now();

        user.setPassword(
                encoder.encode(
                        request.newPassword()
                )
        );

        user.setPasswordChangedAt(
                now
        );

        authSessionSecurityService
                .revokeAllForUser(
                        user,
                        AuthSessionRevokeReason.PASSWORD_CHANGED,
                        now
                );

        deviceCredentialService.revokeAllForUser(
                user.getId(),
                now
        );

        userRepository.save(
                user
        );

        return new AuthMessageResponse(
                "Password changed successfully"
        );
    }

    private void checkAccountCanLogin(
            User user
    ) {
        if (user.getStatus()
                == AccountStatus.EMAIL_NOT_VERIFIED) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Email is not verified"
            );
        }

        if (user.getStatus()
                == AccountStatus.BLOCKED) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Account is blocked"
            );
        }

        if (user.getStatus()
                == AccountStatus.DISABLED) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Account is disabled"
            );
        }

        if (user.getStatus()
                != AccountStatus.ACTIVE) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Account is not active"
            );
        }
    }

    private String normalizeEmail(
            String value
    ) {
        if (value == null
                || value.isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Email is required"
            );
        }

        String email =
                value.strip()
                        .toLowerCase(
                                Locale.ROOT
                        );

        if (email.length() > 254
                || email.contains(" ")
                || !email.matches(
                "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"
        )) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid email"
            );
        }

        return email;
    }

    private String normalizeDisplayName(
            String value
    ) {
        if (value == null
                || value.isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Display name is required"
            );
        }

        String displayName =
                value.strip();

        if (displayName.length() > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Display name is too long"
            );
        }

        return displayName;
    }

    private void checkIpNotBlocked(
            String ipAddress,
            String message
    ) {
        if (loginAttemptService
                .isBlocked(
                        ipAddress
                )) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    message
            );
        }
    }

    private String extractEmailFromAuthHeader(
            String authHeader
    ) {
        if (authHeader == null
                || !authHeader.startsWith(
                AUTH_BEARER_PREFIX
        )) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization header is missing"
            );
        }

        String token =
                authHeader.substring(
                        AUTH_BEARER_PREFIX.length()
                );

        String email =
                authSessionSecurityService
                        .validateAndExtractEmail(
                                token
                        )
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.UNAUTHORIZED,
                                                "Invalid token"
                                        )
                        );

        return normalizeEmail(
                email
        );
    }
}
