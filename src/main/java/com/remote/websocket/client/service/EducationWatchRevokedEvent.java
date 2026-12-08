package com.remote.websocket.client.service;

public record EducationWatchRevokedEvent(
        Long educationSessionId,
        Long pcId,
        String viewerUsername
) {
    public EducationWatchRevokedEvent(Long educationSessionId, Long pcId) {
        this(educationSessionId, pcId, null);
    }
}
