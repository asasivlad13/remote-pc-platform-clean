package com.remote.websocket.client.service;

public record SupportWatchRevokedEvent(
        Long supportSessionId,
        Long pcId
) {
}