package com.remote.support.service;

import com.remote.core.exception.BusinessException;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.pc.model.Pc;
import com.remote.pc.model.PcStatus;
import com.remote.pc.repository.PcRepository;
import com.remote.support.dto.SupportSessionResponse;
import com.remote.support.model.SupportSession;
import com.remote.support.model.SupportSessionStatus;
import com.remote.support.repository.SupportSessionRepository;
import com.remote.websocket.client.service.SupportWatchRevokedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;

@Service
public class SupportSessionService {

    private final SupportSessionRepository supportSessionRepository;
    private final UserRepository userRepository;
    private final PcRepository pcRepository;
    private final ApplicationEventPublisher eventPublisher;

    private final SecureRandom random = new SecureRandom();

    public SupportSessionService(SupportSessionRepository supportSessionRepository,
                                 UserRepository userRepository,
                                 PcRepository pcRepository,
                                 ApplicationEventPublisher eventPublisher) {
        this.supportSessionRepository = supportSessionRepository;
        this.userRepository = userRepository;
        this.pcRepository = pcRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public SupportSessionResponse create(String operatorUsername, String title) {
        User operator = findUser(operatorUsername);

        finishOldActiveOperatorSessions(operator);

        SupportSession session = new SupportSession();
        session.setSessionCode(generateUniqueCode());
        session.setTitle(title == null || title.isBlank()
                ? "Сессия технической поддержки"
                : title.trim());
        session.setOperator(operator);
        session.setStatus(SupportSessionStatus.WAITING_CLIENT);

        return toResponse(supportSessionRepository.save(session));
    }

    @Transactional(readOnly = true)
    public SupportSessionResponse getByCode(String username, String sessionCode) {
        User currentUser = findUser(username);
        SupportSession session = findSession(sessionCode);

        boolean isOperator = session.getOperator().getId().equals(currentUser.getId());
        boolean isClient = session.getClient() != null
                && session.getClient().getId().equals(currentUser.getId());

        if (!isOperator && !isClient) {
            throw forbidden(
                    "SUPPORT_SESSION_ACCESS_FORBIDDEN",
                    "Нет доступа к этой сессии технической поддержки"
            );
        }

        if (isFinishedOrCancelled(session)) {
            throw conflict("SUPPORT_SESSION_FINISHED", "Сессия технической поддержки уже завершена");
        }

        return toResponse(session);
    }

    @Transactional
    public SupportSessionResponse join(String clientUsername, String sessionCode, Long pcId) {
        User client = findUser(clientUsername);
        SupportSession session = findSession(sessionCode);

        if (isFinishedOrCancelled(session)) {
            throw conflict("SUPPORT_SESSION_FINISHED", "Сессия технической поддержки уже завершена");
        }

        if (session.getStatus() != SupportSessionStatus.WAITING_CLIENT) {
            throw conflict("SUPPORT_SESSION_NOT_JOINABLE", "Сессия недоступна для подключения");
        }

        if (session.getClient() != null && !session.getClient().getId().equals(client.getId())) {
            throw conflict("SUPPORT_SESSION_HAS_ANOTHER_CLIENT", "К этой сессии уже подключён другой клиент");
        }

        if (session.getOperator().getId().equals(client.getId())) {
            throw forbidden("OPERATOR_CANNOT_JOIN_AS_CLIENT", "Оператор не может подключиться как клиент");
        }

        Pc clientPc = findSelectedClientPc(clientUsername, pcId);

        session.setClient(client);
        session.setClientPc(clientPc);
        session.setStatus(SupportSessionStatus.ACTIVE);
        session.setStartedAt(Instant.now());

        return toResponse(supportSessionRepository.save(session));
    }

    @Transactional
    public SupportSessionResponse finish(String username, String sessionCode) {
        User currentUser = findUser(username);
        SupportSession session = findSession(sessionCode);

        boolean isOperator = session.getOperator().getId().equals(currentUser.getId());
        boolean isClient = session.getClient() != null
                && session.getClient().getId().equals(currentUser.getId());

        if (!isOperator && !isClient) {
            throw forbidden("SUPPORT_SESSION_FINISH_FORBIDDEN", "Нет доступа к завершению этой сессии");
        }

        if (!isFinishedOrCancelled(session)) {
            session.finish();
            revokeWatch(session);
        }

        return toResponse(supportSessionRepository.save(session));
    }

    @Transactional
    public SupportSessionResponse setScreenSharing(String clientUsername, String sessionCode, boolean enabled) {
        User client = findUser(clientUsername);
        SupportSession session = findSession(sessionCode);

        checkActive(session);
        checkClient(session, client);

        if (!enabled || !session.isScreenSharing()) {
            session.setControlRequested(false);
            session.setControlAllowed(false);
            session.setControlRequestedAt(null);
            session.setControlAllowedAt(null);
        }

        session.setScreenSharing(enabled);

        SupportSession saved = supportSessionRepository.save(session);

        if (!enabled) {
            revokeWatch(saved);
        }

        return toResponse(saved);
    }

    @Transactional
    public SupportSessionResponse requestControl(String operatorUsername, String sessionCode) {
        User operator = findUser(operatorUsername);
        SupportSession session = findSession(sessionCode);

        checkActive(session);

        if (!session.getOperator().getId().equals(operator.getId())) {
            throw forbidden("ONLY_OPERATOR_CAN_REQUEST_CONTROL", "Только оператор может запросить управление");
        }

        if (!session.isScreenSharing()) {
            throw conflict("SCREEN_SHARING_DISABLED", "Клиент ещё не разрешил демонстрацию экрана");
        }

        session.setControlRequested(true);
        session.setControlAllowed(false);
        session.setControlRequestedAt(Instant.now());
        session.setControlAllowedAt(null);

        return toResponse(supportSessionRepository.save(session));
    }

    @Transactional
    public SupportSessionResponse allowControl(String clientUsername, String sessionCode) {
        User client = findUser(clientUsername);
        SupportSession session = findSession(sessionCode);

        checkActive(session);
        checkClient(session, client);

        if (!session.isScreenSharing()) {
            throw conflict("SCREEN_SHARING_DISABLED", "Демонстрация экрана отключена");
        }

        if (!session.isControlRequested()) {
            throw conflict("CONTROL_NOT_REQUESTED", "Оператор ещё не запрашивал управление");
        }

        session.setControlAllowed(true);
        session.setControlAllowedAt(Instant.now());

        return toResponse(supportSessionRepository.save(session));
    }

    @Transactional
    public SupportSessionResponse denyControl(String clientUsername, String sessionCode) {
        User client = findUser(clientUsername);
        SupportSession session = findSession(sessionCode);

        checkActive(session);
        checkClient(session, client);

        session.setControlRequested(false);
        session.setControlAllowed(false);
        session.setControlRequestedAt(null);
        session.setControlAllowedAt(null);

        return toResponse(supportSessionRepository.save(session));
    }

    @Transactional(readOnly = true)
    public SupportSessionResponse getMyActiveOperatorSession(String username) {
        User operator = findUser(username);

        SupportSessionResponse active = supportSessionRepository
                .findFirstByOperatorAndStatusOrderByCreatedAtDesc(operator, SupportSessionStatus.ACTIVE)
                .map(this::toResponse)
                .orElse(null);

        if (active != null) {
            return active;
        }

        return supportSessionRepository
                .findFirstByOperatorAndStatusOrderByCreatedAtDesc(operator, SupportSessionStatus.WAITING_CLIENT)
                .map(this::toResponse)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public SupportSessionResponse getMyActiveClientSession(String username) {
        User client = findUser(username);

        return supportSessionRepository
                .findFirstByClientAndStatusOrderByCreatedAtDesc(client, SupportSessionStatus.ACTIVE)
                .map(this::toResponse)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean hasOperatorControl(String operatorUsername, Long supportSessionId, Long targetPcId) {
        if (supportSessionId == null) {
            return false;
        }

        User operator = findUser(operatorUsername);

        SupportSession session = supportSessionRepository.findById(supportSessionId)
                .orElse(null);

        if (session == null || session.getStatus() != SupportSessionStatus.ACTIVE) {
            return false;
        }

        if (session.getOperator() == null || !session.getOperator().getId().equals(operator.getId())) {
            return false;
        }

        if (session.getClientPc() == null || targetPcId == null
                || !session.getClientPc().getId().equals(targetPcId)) {
            return false;
        }

        return session.isScreenSharing() && session.isControlAllowed();
    }

    private void revokeWatch(SupportSession session) {
        if (session.getId() != null && session.getClientPc() != null) {
            eventPublisher.publishEvent(
                    new SupportWatchRevokedEvent(
                            session.getId(),
                            session.getClientPc().getId()
                    )
            );
        }
    }

    private Pc findSelectedClientPc(String clientUsername, Long pcId) {
        Pc pc = pcRepository.findByIdAndUser_Email(pcId, clientUsername)
                .orElseThrow(() -> forbidden(
                        "SUPPORT_PC_ACCESS_FORBIDDEN",
                        "Выбранный компьютер недоступен клиенту"
                ));

        if (pc.getStatus() != PcStatus.ONLINE) {
            throw conflict(
                    "CLIENT_PC_OFFLINE",
                    "Выбранный компьютер не подключён. Запустите агент и повторите вход."
            );
        }

        return pc;
    }

    private void finishOldActiveOperatorSessions(User operator) {
        supportSessionRepository
                .findByOperatorAndStatusOrderByCreatedAtDesc(operator, SupportSessionStatus.ACTIVE)
                .forEach(session -> {
                    session.finish();
                    supportSessionRepository.save(session);
                    revokeWatch(session);
                });

        supportSessionRepository
                .findByOperatorAndStatusOrderByCreatedAtDesc(operator, SupportSessionStatus.WAITING_CLIENT)
                .forEach(session -> {
                    session.cancel();
                    supportSessionRepository.save(session);
                });
    }

    private User findUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> notFound("USER_NOT_FOUND", "Пользователь не найден"));
    }

    private SupportSession findSession(String sessionCode) {
        return supportSessionRepository.findBySessionCode(sessionCode)
                .orElseThrow(() -> notFound("SUPPORT_SESSION_NOT_FOUND", "Сессия технической поддержки не найдена"));
    }

    private void checkActive(SupportSession session) {
        if (session.getStatus() != SupportSessionStatus.ACTIVE) {
            throw conflict("SUPPORT_SESSION_NOT_ACTIVE", "Сессия техподдержки не активна");
        }

        if (session.getClient() == null || session.getClientPc() == null) {
            throw conflict("SUPPORT_CLIENT_NOT_CONNECTED", "К сессии ещё не подключён клиент");
        }
    }

    private void checkClient(SupportSession session, User client) {
        if (session.getClient() == null || !session.getClient().getId().equals(client.getId())) {
            throw forbidden("ONLY_SESSION_CLIENT_ALLOWED", "Только клиент этой сессии может выполнить действие");
        }
    }

    private boolean isFinishedOrCancelled(SupportSession session) {
        return session.getStatus() == SupportSessionStatus.FINISHED
                || session.getStatus() == SupportSessionStatus.CANCELLED;
    }

    private String generateUniqueCode() {
        String code;

        do {
            code = String.valueOf(100000 + random.nextInt(900000));
        } while (supportSessionRepository.existsBySessionCode(code));

        return code;
    }

    private SupportSessionResponse toResponse(SupportSession session) {
        return new SupportSessionResponse(
                session.getId(),
                session.getSessionCode(),
                session.getTitle(),
                session.getStatus(),
                session.getCreatedAt(),
                session.getStartedAt(),
                session.getFinishedAt(),

                session.getOperator().getId(),
                session.getOperator().getUsername(),

                session.getClient() != null ? session.getClient().getId() : null,
                session.getClient() != null ? session.getClient().getUsername() : null,

                session.getClientPc() != null ? session.getClientPc().getId() : null,
                session.getClientPc() != null ? session.getClientPc().getName() : null,
                session.getClientPc() != null && session.getClientPc().getStatus() != null
                        ? session.getClientPc().getStatus().name()
                        : null,
                session.getClientPc() != null ? session.getClientPc().getWebrtcUrl() : null,
                session.getClientPc() != null ? session.getClientPc().getStreamName() : null,
                session.getClientPc() != null ? session.getClientPc().getScreenWidth() : null,
                session.getClientPc() != null ? session.getClientPc().getScreenHeight() : null,
                session.getClientPc() != null ? session.getClientPc().getScreenWidth() : null,
                session.getClientPc() != null ? session.getClientPc().getScreenHeight() : null,

                session.isScreenSharing(),
                session.isControlRequested(),
                session.isControlAllowed(),
                session.getControlRequestedAt(),
                session.getControlAllowedAt()
        );
    }

    private BusinessException forbidden(String code, String message) {
        return new BusinessException(HttpStatus.FORBIDDEN, code, message);
    }

    private BusinessException notFound(String code, String message) {
        return new BusinessException(HttpStatus.NOT_FOUND, code, message);
    }

    private BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }
}