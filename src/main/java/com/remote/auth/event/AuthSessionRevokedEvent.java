package com.remote.auth.event;

import java.util.UUID;

public record AuthSessionRevokedEvent(UUID sessionId) {
}
