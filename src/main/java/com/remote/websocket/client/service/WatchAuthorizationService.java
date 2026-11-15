package com.remote.websocket.client.service;

import com.remote.auth.security.JwtUtil;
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

import java.util.Optional;

@Service
public class WatchAuthorizationService {

    private final JwtUtil jwtUtil;
    private final AuthSessionSecurityService authSecurity;
    private final UserRepository userRepository;
    private final PcRepository pcRepository;
    private final EducationSessionRepository educationSessions;
    private final EducationSessionParticipantRepository participants;
    private final SupportSessionRepository supportSessions;

    public WatchAuthorizationService(
            JwtUtil jwtUtil,
            AuthSessionSecurityService authSecurity,
            UserRepository userRepository,
            PcRepository pcRepository,
            EducationSessionRepository educationSessions,
            EducationSessionParticipantRepository participants,
            SupportSessionRepository supportSessions
    ) {
        this.jwtUtil = jwtUtil;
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
            return Optional.empty();
        }
        JsonNode pcNode = json.get("pcId");
        if (pcNode == null || !pcNode.isIntegralNumber() || !pcNode.canConvertToLong()) {
            return Optional.empty();
        }
        long pcId = pcNode.asLong();
        if (pcId <= 0) {
            return Optional.empty();
        }
        String token = text(json, "token");
        if (token == null) {
            return Optional.empty();
        }
        try {
            if (!jwtUtil.validateToken(token)
                    || !JwtUtil.SESSION_ACCESS_TOKEN_TYPE.equals(jwtUtil.extractTokenType(token))) {
                return Optional.empty();
            }
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }

        Optional<String> email = authSecurity.validateAndExtractEmail(token);
        if (email.isEmpty()) {
            return Optional.empty();
        }
        Optional<User> userOptional = userRepository.findByEmail(email.get());
        if (userOptional.isEmpty()) {
            return Optional.empty();
        }
        User user = userOptional.get();
        if (!user.isEnabled() || !user.isAccountNonLocked()
                || !user.isAccountNonExpired() || !user.isCredentialsNonExpired()) {
            return Optional.empty();
        }
        Optional<Pc> pcOptional = pcRepository.findById(pcId);
        if (pcOptional.isEmpty()) {
            return Optional.empty();
        }
        Pc pc = pcOptional.get();

        // The ID comes exclusively from the validated database entity, not client JSON.
        Long educationSessionId = null;
        switch (profile) {
            case "personal" -> {
                if (!canViewPersonal(user, pc)) {
                    return Optional.empty();
                }
            }
            case "education_student" -> {
                Optional<Long> authorizedSessionId = authorizeEducationStudent(
                        user, pc, text(json, "educationCode"));
                if (authorizedSessionId.isEmpty()) {
                    return Optional.empty();
                }
                educationSessionId = authorizedSessionId.get();
            }
            case "support_operator_view_client" -> {
                if (!canViewSupport(user, pc, text(json, "supportCode"))) {
                    return Optional.empty();
                }
            }
            default -> {
                return Optional.empty();
            }
        }

        return Optional.of(new AuthorizedWatch(user, pc, profile, educationSessionId));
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

    private boolean canViewSupport(User operator, Pc pc, String supportCode) {
        if (supportCode == null) {
            return false;
        }
        Optional<SupportSession> optionalSession = supportSessions.findBySessionCode(supportCode);
        if (optionalSession.isEmpty()) {
            return false;
        }
        SupportSession session = optionalSession.get();
        return session.getStatus() == SupportSessionStatus.ACTIVE
                && session.getOperator() != null
                && session.getOperator().getId().equals(operator.getId())
                && session.getClient() != null
                && session.getClientPc() != null
                && session.getClientPc().getId().equals(pc.getId());
    }

    private String text(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || !value.isTextual()) {
            return null;
        }
        String result = value.asString().trim();
        return result.isEmpty() ? null : result;
    }

    public record AuthorizedWatch(User user, Pc pc, String profile, Long educationSessionId) {
    }
}
