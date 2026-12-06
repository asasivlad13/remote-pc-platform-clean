package com.remote.file.service;

import com.remote.file.dto.StoredFileInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class FileStorageService {

    private static final Duration DOWNLOAD_TTL = Duration.ofMinutes(15);

    private final Path storageDir;
    private final FileCryptoService fileCryptoService;
    private final Map<String, StoredFile> files = new ConcurrentHashMap<>();

    private record StoredFile(
            StoredFileInfo info,
            Long pcId,
            Long ownerId
    ) {
    }

    public record EncryptedDownload(
            StoredFileInfo info,
            Resource resource
    ) {
    }

    public FileStorageService(
            @Value("${remote.files.storage-dir:uploads/remote-files}") String storageDir,
            FileCryptoService fileCryptoService
    ) throws IOException {
        this.storageDir = Path.of(storageDir).toAbsolutePath().normalize();
        this.fileCryptoService = fileCryptoService;

        Files.createDirectories(this.storageDir);

        log.info(
                "Remote file storage initialized: storageDir={}",
                this.storageDir
        );
    }

    public StoredFileInfo storeEncrypted(MultipartFile file,
                                         Long pcId,
                                         Long ownerId) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File is empty");
        }

        String fileId = UUID.randomUUID().toString();
        String originalFileName = sanitizeFileName(file.getOriginalFilename());
        String storedFileName =
                fileId + "_" + originalFileName + ".enc";

        Path targetPath = storageDir
                .resolve(storedFileName)
                .normalize();

        FileCryptoService.CryptoData cryptoData =
                fileCryptoService.generateCryptoData();

        try (var inputStream = file.getInputStream();
             var outputStream = Files.newOutputStream(targetPath)) {

            fileCryptoService.encrypt(
                    inputStream,
                    outputStream,
                    cryptoData.encryptionKey(),
                    cryptoData.iv()
            );
        }

        StoredFileInfo info = new StoredFileInfo(
                fileId,
                originalFileName,
                file.getSize(),
                cryptoData.encryptionKey(),
                cryptoData.iv()
        );

        files.put(fileId, new StoredFile(info, pcId, ownerId));

        log.info(
                "File encrypted and stored: fileId={}, originalFileName={}, storedPath={}, size={}",
                fileId,
                originalFileName,
                targetPath,
                file.getSize()
        );

        return info;
    }

    public synchronized EncryptedDownload loadEncryptedAsResourceOnce(
            String fileId,
            Long pcId,
            Long ownerId
    ) {
        StoredFile storedFile = files.get(fileId);

        if (storedFile == null
                || !storedFile.pcId().equals(pcId)
                || !storedFile.ownerId().equals(ownerId)) {
            return null;
        }

        StoredFileInfo info = storedFile.info();

        if (!Instant.now().isBefore(
                info.getCreatedAt().plus(DOWNLOAD_TTL)
        )) {
            return null;
        }
        if (info.isDownloaded()) {
            throw new IllegalStateException(
                    "Download link already used: " + fileId
            );
        }

        Path filePath = storageDir
                .resolve(
                        fileId
                                + "_"
                                + info.getFileName()
                                + ".enc"
                )
                .normalize();

        if (!Files.exists(filePath)) {
            throw new IllegalArgumentException(
                    "Encrypted file does not exist on disk"
            );
        }

        info.markDownloaded();

        try {
            log.info(
                    "One-time encrypted file resource loaded: fileId={}, fileName={}",
                    fileId,
                    info.getFileName()
            );

            return new EncryptedDownload(info, new UrlResource(filePath.toUri()));

        } catch (MalformedURLException e) {
            throw new IllegalArgumentException(
                    "Cannot load encrypted file",
                    e
            );
        }
    }

    public synchronized void cleanupExpiredMetadata() {
        Instant now = Instant.now();

        files.entrySet().removeIf(entry ->
                !now.isBefore(
                        entry.getValue().info().getCreatedAt().plus(DOWNLOAD_TTL)
                )
        );
    }

    private String sanitizeFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "unknown_file";
        }

        return fileName.replaceAll(
                "[\\\\/:*?\"<>|]",
                "_"
        );
    }
}