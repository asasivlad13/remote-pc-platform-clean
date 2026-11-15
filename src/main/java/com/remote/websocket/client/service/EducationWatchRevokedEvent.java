package com.remote.websocket.client.service;

/** A committed education session must no longer have active student viewers. */
public record EducationWatchRevokedEvent(Long educationSessionId, Long pcId) {}
