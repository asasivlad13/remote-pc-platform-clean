package com.remote.auth.event;

public record UserAuthenticationRevokedEvent(
        String email
) {
}
