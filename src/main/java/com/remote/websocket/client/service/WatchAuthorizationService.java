package com.remote.websocket.client.service;

import com.remote.auth.service.AuthSessionSecurityService;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.education.model.EducationParticipantStatus;
import com.remote.education.model.EducationSession;
import com.remote.education.model.EducationSessionStatus;
import com.remote.education.repository.EducationSessionParticipantRepository;
import com.remote.education.repository.EducationSessionRepository;
import com.remote.pc.model.Pc;
import com.remote.pc.repository.PcRepository;
import com.remote.support.model.SupportSession;
import com.remote.support.model.SupportSessionStatus;
import com.remote.support.repository.SupportSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@lombok.extern.slf4j.Slf4j
@Service
public class WatchAuthorizationService {

    private final AuthSessionSecurityService authSecurity;
    private final UserRepository userRepository;
    private final PcRepository pcRepository;
    private final EducationSessionRepository educationSessions;
    private final EducationSessionParticipantRepository participants;
    private final SupportSessionRepository supportSessions;

    public WatchAuthorizationService(
            AuthSessionSecurityService authSecurity,
            UserRepository userRepository,
            PcRepository pcRepository,
            EducationSessionRepository educationSessions,
            EducationSessionParticipantRepository participants,
            SupportSessionRepository supportSessions
    ) {
        this.authSecurity = authSecurity;
        this.userRepository = userRepository;
        this.pcRepository = pcRepository;
        this.educationSessions = educationSessions;
        this.participants = participants;
        this.supportSessions = supportSessions;
    }

    @Transactional(readOnly = true)
    public Optional<AuthorizedWatch> authorize(JsonNode json, String profile) {
        if (json == null || profile == null) {
            log.warn("Watch denied: reason=INVALID_REQUEST");
            return Optional.empty();
        }
        JsonNode pcNode = json.get("pcId");
        if (pcNode == null || !pcNode.isIntegralNumber() || !pcNode.canConvertToLong()) {
            log.warn("Watch denied: reason=INVALID_PC_ID_FORMAT");
            return Optional.empty();
        }
        long pcId = pcNode.asLong();
        if (pcId <= 0) {
            log.warn("Watch denied: reason=INVALID_PC_ID_VALUE");
            return Optional.empty();
        }
        String token = text(json, "token");
        if (token == null) {
            log.warn("Watch denied: reason=TOKEN_MISSING");
            return Optional.empty();
        }
        var validated = authSecurity.validateSessionAccess(token);

        if (validated.isEmpty()) {
            log.warn("Watch denied: reason=AUTH_SESSION_INVALID");
            return Optional.empty();
        }

        var authSession = validated.get();

        Optional<User> userOptional = userRepository.findByEmail(
                authSession.email()
        );

        if (userOptional.isEmpty()) {
            log.warn("Watch denied: reason=USER_NOT_FOUND");
            return Optional.empty();
        }
        User user = userOptional.get();
        if (!user.isEnabled() || !user.isAccountNonLocked()
                || !user.isAccountNonExpired() || !user.isCredentialsNonExpired()) {
            log.warn("Watch denied: reason=USER_ACCOUNT_INACTIVE");
            return Optional.empty();
        }
        Optional<Pc> pcOptional = pcRepository.findById(pcId);
        if (pcOptional.isEmpty()) {
            log.warn("Watch denied: reason=PC_NOT_FOUND");
            return Optional.empty();
        }
        Pc pc = pcOptional.get();

        // The ID comes exclusively from the validated database entity, not client JSON.
        Long educationSessionId = null;
        Long supportSessionId = null;
        switch (profile) {
            case "personal" -> {
                if (!canViewPersonal(user, pc)) {
                    log.warn("Watch denied: reason=PC_OWNER_MISMATCH");
                    return Optional.empty();
                }
            }
            case "education_student" -> {
                Optional<Long> authorizedSessionId = authorizeEducationStudent(
                        user, pc, text(json, "educationCode"));
                if (authorizedSessionId.isEmpty()) {
                    log.warn("Watch denied: reason=EDUCATION_ACCESS_DENIED");
                    return Optional.empty();
                }
                educationSessionId = authorizedSessionId.get();
            }
            case "education_teacher_view_student" -> {
                Optional<Long> authorizedSessionId = authorizeEducationTeacher(
                        user, pc, text(json, "educationCode"));

                if (authorizedSessionId.isEmpty()) {
                    log.warn("Watch denied: reason=EDUCATION_SCREEN_SHARE_ACCESS_DENIED");
                    return Optional.empty();
                }

                educationSessionId = authorizedSessionId.get();
            }
            case "support_operator_view_client" -> {
                Optional<Long> authorizedSessionId = authorizeSupport(
                        user, pc, text(json, "supportCode"));
                if (authorizedSessionId.isEmpty()) {
                    log.warn("Watch denied: reason=SUPPORT_ACCESS_DENIED");
                    return Optional.empty();
                }
                supportSessionId = authorizedSessionId.get();
            }
            default -> {
                log.warn("Watch denied: reason=UNSUPPORTED_PROFILE");
                return Optional.empty();
            }
        }

        return Optional.of(new AuthorizedWatch(
                user,
                pc,
                profile,
                educationSessionId,
                supportSessionId,
                authSession.sessionId(),
                authSession.expiresAt()
        ));
    }

    private boolean canViewPersonal(User user, Pc pc) {
        return pc.getUser() != null && pc.getUser().getId().equals(user.getId());
    }

    private Optional<Long> authorizeEducationStudent(User student, Pc pc, String educationCode) {
        if (educationCode == null) {
            return Optional.empty();
        }
        Optional<EducationSession> optionalSession = educationSessions.findBySessionCode(educationCode);
        if (optionalSession.isEmpty()) {
            return Optional.empty();
        }
        EducationSession session = optionalSession.get();
        if (session.getStatus() != EducationSessionStatus.ACTIVE
                || session.getTeacherPc() == null
                || !session.getTeacherPc().getId().equals(pc.getId())) {
            return Optional.empty();
        }
        boolean approved = participants.findByEducationSessionAndStudent(session, student)
                .map(participant -> participant.getStatus() == EducationParticipantStatus.APPROVED)
                .orElse(false);
        return approved && session.getId() != null
                ? Optional.of(session.getId()) : Optional.empty();
    }

    private Optional<Long> authorizeEducationTeacher(
            User teacher,
            Pc pc,
            String educationCode
    ) {
        if (educationCode == null || pc.getUser() == null) {
            return Optional.empty();
        }

        return educationSessions.findBySessionCode(educationCode)
                .filter(session ->
                        session.getStatus() == EducationSessionStatus.ACTIVE
                                && Boolean.TRUE.equals(session.getAllowStudentScreenShare())
                                && session.getTeacher().getId().equals(teacher.getId()))
                .filter(session ->
                        participants.findByEducationSessionAndStudent(
                                        session, pc.getUser())
                                .map(participant ->
                                        participant.getStatus() == EducationParticipantStatus.APPROVED
                                                && participant.isScreenShareActive()
                                                && pc.getId().equals(participant.getScreenSharePcId()))
                                .orElse(false))
                .map(EducationSession::getId);
    }

    private Optional<Long> authorizeSupport(User operator, Pc pc, String supportCode) {
        if (supportCode == null) {
            return Optional.empty();
        }
        return supportSessions.findBySessionCode(supportCode)
                .filter(session ->
                        session.getStatus() == SupportSessionStatus.ACTIVE
                        && session.isScreenSharing()
                        && session.getOperator() != null
                        && session.getOperator().getId().equals(operator.getId())
                        && session.getClient() != null
                        && session.getClientPc() != null
                        && session.getClientPc().getId().equals(pc.getId()))
                .map(SupportSession::getId);
    }

    private String text(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || !value.isTextual()) {
            return null;
        }
        String result = value.asString().trim();
        return result.isEmpty() ? null : result;
    }

    public record AuthorizedWatch(User user, Pc pc, String profile, Long educationSessionId, Long supportSessionId, UUID authSessionId, Instant expiresAt) {
    }
}
