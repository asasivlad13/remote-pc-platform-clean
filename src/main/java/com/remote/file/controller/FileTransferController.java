package com.remote.file.controller;

import com.remote.auth.service.DeviceCredentialService;
import com.remote.core.exception.BusinessException;
import com.remote.core.service.CurrentUserService;
import com.remote.file.dto.StoredFileInfo;
import org.springframework.http.HttpStatus;
import com.remote.file.service.FileTransferService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/files")
public class FileTransferController {

    private final FileTransferService fileTransferService;
    private final CurrentUserService currentUserService;
    private final DeviceCredentialService deviceCredentialService;

    @PostMapping("/upload")
    public StoredFileInfo uploadFile(@RequestParam("pcId") Long pcId,
                                     @RequestParam("file") MultipartFile file,
                                     HttpServletRequest request) throws IOException {
        String email;

        try {
            email = currentUserService.extractUsername(request);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Требуется авторизация"
            );
        }

        return fileTransferService.uploadFile(
                pcId,
                file,
                email
        );
    }

    @GetMapping("/download/{fileId}")
    public ResponseEntity<?> downloadFile(
            @PathVariable String fileId,
            @RequestHeader(value = "Authorization", required = false)
            String authorization,
            @RequestHeader(value = "X-Installation-Id", required = false)
            UUID installationId
    ) {
        if (authorization == null
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED,
                    "DEVICE_AUTHENTICATION_REQUIRED",
                    "Требуется авторизация устройства"
            );
        }

        DeviceCredentialService.AuthenticatedDevice device =
                deviceCredentialService.authenticate(
                        installationId,
                        authorization.substring(7).strip()
                ).orElseThrow(() -> new BusinessException(
                        HttpStatus.UNAUTHORIZED,
                        "DEVICE_AUTHENTICATION_REQUIRED",
                        "Требуется авторизация устройства"
                ));

        return fileTransferService.downloadFile(
                fileId,
                device.pcId(),
                device.userId()
        );
    }
}