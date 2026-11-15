
package com.remote.pc.controller;

import com.remote.auth.service.DeviceCredentialService;
import com.remote.pc.dto.AgentPcRenameRequest;
import com.remote.pc.dto.PcResponseDto;
import com.remote.pc.service.PcService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

@RestController
@RequestMapping("/agent/pc")
public class AgentPcController {

    private final DeviceCredentialService deviceCredentialService;
    private final PcService pcService;

    public AgentPcController(
            DeviceCredentialService deviceCredentialService,
            PcService pcService
    ) {
        this.deviceCredentialService = deviceCredentialService;
        this.pcService = pcService;
    }

    @PatchMapping("/name")
    public PcResponseDto renamePc(
            @Valid @RequestBody AgentPcRenameRequest request,
            @RequestHeader("Authorization") String authorization
    ) {
        String credential = extractCredential(authorization);

        DeviceCredentialService.AuthenticatedDevice device =
                deviceCredentialService.authenticate(
                        request.installationId(),
                        credential
                ).orElseThrow(
                        () -> new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "Invalid device credential"
                        )
                );

        return pcService.renamePcForDevice(
                device.pcId(),
                device.installationId(),
                device.userId(),
                request.name()
        );
    }

    private String extractCredential(String authorization) {
        if (authorization == null
                || !authorization.regionMatches(
                true,
                0,
                "Bearer ",
                0,
                7
        )) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Device credential is required"
            );
        }

        String credential = authorization.substring(7).strip();

        if (credential.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Device credential is required"
            );
        }

        return credential;
    }
}
