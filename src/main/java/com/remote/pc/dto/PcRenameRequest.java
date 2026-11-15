package com.remote.pc.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PcRenameRequest(
        @NotBlank
        @Size(max = 100)
        String name
) {
}