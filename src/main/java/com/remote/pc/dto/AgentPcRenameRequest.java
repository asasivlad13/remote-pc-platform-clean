
package com.remote.pc.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AgentPcRenameRequest(
        @NotNull
        UUID installationId,

        @NotBlank
        @Size(max = 100)
        String name
) {
}
