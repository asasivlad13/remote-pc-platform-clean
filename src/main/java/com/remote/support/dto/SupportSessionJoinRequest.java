package com.remote.support.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record SupportSessionJoinRequest(
        @NotNull
        @Positive
        Long pcId
) {
}