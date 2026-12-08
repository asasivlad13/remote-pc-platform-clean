package com.remote.websocket.client.service;

import com.remote.education.service.EducationControlService;
import com.remote.service.SessionPermissionService;
import com.remote.support.service.SupportSessionService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import static com.remote.common.ServerConstants.*;

@Service
public class CommandAuthorizationService {

    private final SessionPermissionService sessionPermissionService;
    private final EducationControlService educationControlService;
    private final SupportSessionService supportSessionService;

    public CommandAuthorizationService(
            SessionPermissionService sessionPermissionService,
            EducationControlService educationControlService,
            SupportSessionService supportSessionService
    ) {
        this.sessionPermissionService = sessionPermissionService;
        this.educationControlService = educationControlService;
        this.supportSessionService = supportSessionService;
    }

    public boolean isAllowed(
            String profile,
            String action,
            String username,
            Long pcId,
            Long educationSessionId,
            JsonNode json
    ) {
        if (profile == null || action == null || action.isBlank()
                || username == null || username.isBlank()
                || "unknown".equals(username)
                || pcId == null || pcId <= 0 || json == null) {
            return false;
        }

        // Обязательно: WebSocketClientHandler должен предварительно
        // проверять авторизованный watch на тот же pcId.
        if (PROFILE_PERSONAL.equals(profile)) {
            return sessionPermissionService.isCommandAllowed(profile, action)
                    || isGamepadAction(action);
        }

        if (PROFILE_EDUCATION_STUDENT.equals(profile)) {
            return isRemoteControlAction(action)
                    && educationControlService.hasAuthorizedControl(
                    username,
                    educationSessionId,
                    pcId,
                    false
            );
        }

        if (PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT.equals(profile)) {
            String supportCode = readCode(json, "supportCode");
            return supportCode != null
                    && isRemoteControlAction(action)
                    && supportSessionService.hasOperatorControl(
                    username,
                    supportCode,
                    pcId
            );
        }

        return false;
    }

    private String readCode(JsonNode json, String field) {
        JsonNode node = json.get(field);
        if (node == null || !node.isTextual()) {
            return null;
        }
        String code = node.asString().trim();
        return code.isEmpty() ? null : code;
    }

    private boolean isGamepadAction(String action) {
        return ACTION_GAMEPAD_CONNECT.equals(action)
                || ACTION_GAMEPAD_STATE.equals(action)
                || ACTION_GAMEPAD_DISCONNECT.equals(action);
    }

    private boolean isRemoteControlAction(String action) {
        return ACTION_MOUSE_MOVE.equals(action)
                || ACTION_MOUSE_CLICK.equals(action)
                || ACTION_MOUSE_WHEEL.equals(action)
                || ACTION_KEY_PRESS.equals(action)
                || ACTION_KEY_RELEASE.equals(action)
                || ACTION_KEY_COMBO.equals(action);
    }
}
