package com.remote.file.service;

import tools.jackson.databind.ObjectMapper;
import com.remote.core.exception.BusinessException;
import com.remote.file.dto.StoredFileInfo;
import com.remote.pc.repository.PcRepository;
import com.remote.websocket.agent.AgentWebSocketHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static com.remote.common.ServerConstants.ACTION_FILE_DOWNLOAD;

@Slf4j
@RequiredArgsConstructor
@Service
public class FileTransferService {

    private final FileStorageService fileStorageService;
    private final AgentWebSocketHandler agentWebSocketHandler;
    private final PcRepository pcRepository;

    private final ObjectMapper objectMapper;

    public StoredFileInfo uploadFile(Long pcId,
                                     MultipartFile file,
                                     String email) throws IOException {
        Long ownerId = pcRepository
                .findOwnerIdForFileUpload(pcId, email)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.FORBIDDEN,
                        "FILE_ACCESS_DENIED",
                        "Передача файла этому компьютеру запрещена"
                ));

        StoredFileInfo storedFileInfo =
                fileStorageService.storeEncrypted(
                        file,
                        pcId,
                        ownerId
                );

        Map<String, Object> command = new HashMap<>();
        command.put("type", "command");
        command.put("pcId", pcId);
        command.put("action", ACTION_FILE_DOWNLOAD);
        command.put("fileId", storedFileInfo.getFileId());
        command.put("fileName", storedFileInfo.getFileName());
        command.put("fileSize", storedFileInfo.getFileSize());
        command.put("encryptionKey", storedFileInfo.getEncryptionKey());
        command.put("iv", storedFileInfo.getIv());

        agentWebSocketHandler.sendCommandToAgent(
                pcId,
                objectMapper.valueToTree(command)
        );

        log.info(
                "Encrypted file uploaded and download command sent: pcId={}, fileName={}, fileId={}, fileSize={}",
                pcId,
                storedFileInfo.getFileName(),
                storedFileInfo.getFileId(),
                storedFileInfo.getFileSize()
        );

        return storedFileInfo;
    }

    public ResponseEntity<?> downloadFile(
            String fileId,
            Long pcId,
            Long ownerId
    ) {
        try {
            FileStorageService.EncryptedDownload download =
                    fileStorageService.loadEncryptedAsResourceOnce(
                            fileId,
                            pcId,
                            ownerId
                    );

            if (download == null) {
                return ResponseEntity.notFound().build();
            }

            StoredFileInfo info = download.info();
            Resource resource = download.resource();

            String encodedFileName = URLEncoder
                    .encode(
                            info.getFileName() + ".enc",
                            StandardCharsets.UTF_8
                    )
                    .replace("+", "%20");

            log.info(
                    "Encrypted file download started: fileId={}, fileName={}",
                    fileId,
                    info.getFileName()
            );

            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .header(
                            HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename*=UTF-8''" + encodedFileName
                    )
                    .body(resource);

        } catch (IllegalStateException e) {
            log.warn(
                    "One-time download link already used: fileId={}",
                    fileId
            );

            return ResponseEntity
                    .status(HttpStatus.GONE)
                    .body("Download link already used");

        } catch (RuntimeException e) {
            log.error(
                    "Encrypted file download failed: fileId={}",
                    fileId,
                    e
            );

            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Download error: " + e.getMessage());
        }
    }
}
