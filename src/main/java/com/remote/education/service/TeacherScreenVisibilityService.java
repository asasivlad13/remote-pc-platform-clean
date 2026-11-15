package com.remote.education.service;

import com.remote.core.exception.BusinessException;
import com.remote.education.model.EducationSession;
import com.remote.education.model.EducationSessionStatus;
import com.remote.education.repository.EducationSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Только визуальное состояние UI. Не является механизмом защиты WebRTC.
 */
@Service
@RequiredArgsConstructor
public class TeacherScreenVisibilityService {
    private final EducationSessionRepository sessionRepository;
    private final ConcurrentMap<Long, Boolean> visibleBySessionId = new ConcurrentHashMap<>();

    public record VisibilityResponse(boolean visible) { }

    public record VisibilityRequest(boolean visible) { }

    @Transactional(readOnly = true)
    public VisibilityResponse getVisibility(String sessionCode) {
        EducationSession session = findSession(sessionCode);
        if (session.getStatus() != EducationSessionStatus.ACTIVE) {
            return new VisibilityResponse(false);
        }
        return new VisibilityResponse(Boolean.TRUE.equals(visibleBySessionId.get(session.getId())));
    }

    @Transactional(readOnly = true)
    public VisibilityResponse setVisibility(String sessionCode, String username, boolean visible) {
        EducationSession session = findSession(sessionCode);
        if (session.getStatus() != EducationSessionStatus.ACTIVE) {
            throw new BusinessException(HttpStatus.CONFLICT, "SESSION_NOT_ACTIVE", "Учебная сессия не активна");
        }
        if (session.getTeacher() == null || !username.equals(session.getTeacher().getUsername())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ONLY_TEACHER_CAN_SHARE",
                    "Только преподаватель может управлять демонстрацией своего экрана");
        }
        visibleBySessionId.put(session.getId(), visible);
        return new VisibilityResponse(visible);
    }

    @Transactional(readOnly = true)
    public void clear(String sessionCode) {
        sessionRepository.findBySessionCode(sessionCode)
                .ifPresent(session -> visibleBySessionId.remove(session.getId()));
    }

    private EducationSession findSession(String sessionCode) {
        return sessionRepository.findBySessionCode(sessionCode).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "EDUCATION_SESSION_NOT_FOUND",
                        "Учебная сессия не найдена"));
    }
}
