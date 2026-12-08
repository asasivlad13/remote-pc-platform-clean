package com.remote.education.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record ScreenShareRequest(
        @NotBlank
        @Size(min = 6, max = 6)
        String sessionCode,

        @NotNull
        @Positive
        Long pcId
) {
}
