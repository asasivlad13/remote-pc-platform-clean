package com.remote.auth.controller;

import com.remote.auth.dto.AuthMessageResponse;
import com.remote.auth.dto.DeviceCredentialResponse;
import com.remote.auth.service.DeviceCredentialManagementService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RequiredArgsConstructor
@RestController
@RequestMapping("/auth/device-credentials")
public class DeviceCredentialController {

    private final DeviceCredentialManagementService managementService;

    @PostMapping("/{pcId}")
    public DeviceCredentialResponse issueCredential(
            @PathVariable Long pcId,
            @RequestHeader(
                    value = "Authorization",
                    required = false
            ) String authorization
    ) {
        return managementService.issueCredential(
                pcId,
                authorization
        );
    }

    @PostMapping("/{pcId}/rotate")
    public DeviceCredentialResponse rotateCredential(
            @PathVariable Long pcId,
            @RequestHeader(
                    value = "Authorization",
                    required = false
            ) String authorization
    ) {
        return managementService.rotateCredential(
                pcId,
                authorization
        );
    }

    @DeleteMapping("/{pcId}")
    public AuthMessageResponse revokeCredential(
            @PathVariable Long pcId,
            @RequestHeader(
                    value = "Authorization",
                    required = false
            ) String authorization
    ) {
        managementService.revokeCredential(
                pcId,
                authorization
        );

        return new AuthMessageResponse(
                "Device credential revoked successfully"
        );
    }
}
