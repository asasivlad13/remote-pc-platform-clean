package com.remote.file;

import com.remote.auth.service.DeviceCredentialService;
import com.remote.core.service.CurrentUserService;
import com.remote.file.controller.FileTransferController;
import com.remote.file.dto.StoredFileInfo;
import com.remote.file.service.FileCryptoService;
import com.remote.file.service.FileStorageService;
import com.remote.file.service.FileTransferService;
import com.remote.pc.repository.PcRepository;
import com.remote.service.SessionPermissionService;
import com.remote.websocket.agent.AgentWebSocketHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static com.remote.common.ServerConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class FileTransferSecurityTests {

    private static final UUID INSTALLATION_ID = UUID.randomUUID();

    @TempDir
    Path storageDirectory;

    private FileStorageService storage;
    private FileTransferController controller;
    private DeviceCredentialService credentials;

    @BeforeEach
    void setUp() throws Exception {
        FileCryptoService crypto = mock(FileCryptoService.class);

        FileCryptoService.CryptoData cryptoData =
                mock(FileCryptoService.CryptoData.class);

        when(cryptoData.encryptionKey()).thenReturn("test-key");
        when(cryptoData.iv()).thenReturn("test-iv");

        when(crypto.generateCryptoData()).thenReturn(cryptoData);

        doAnswer(invocation -> {
            OutputStream output = invocation.getArgument(1);
            output.write(new byte[]{1, 2, 3});
            return null;
        }).when(crypto).encrypt(
                any(InputStream.class),
                any(OutputStream.class),
                eq("test-key"),
                eq("test-iv")
        );

        storage = new FileStorageService(
                storageDirectory.toString(),
                crypto
        );

        FileTransferService transfer = new FileTransferService(
                storage,
                mock(AgentWebSocketHandler.class),
                mock(PcRepository.class),
                mock(ObjectMapper.class)
        );

        credentials = mock(DeviceCredentialService.class);

        controller = new FileTransferController(
                transfer,
                mock(CurrentUserService.class),
                credentials
        );
    }

    private StoredFileInfo storeTestFile() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "security-test.txt",
                "text/plain",
                "RemoDesk test".getBytes(StandardCharsets.UTF_8)
        );

        return storage.storeEncrypted(file, 10L, 4L);
    }

    private void authenticateDevice(Long pcId, Long ownerId) {
        DeviceCredentialService.AuthenticatedDevice device =
                mock(DeviceCredentialService.AuthenticatedDevice.class);

        when(device.pcId()).thenReturn(pcId);
        when(device.userId()).thenReturn(ownerId);

        when(credentials.authenticate(
                INSTALLATION_ID,
                "test-credential"
        )).thenReturn(Optional.of(device));
    }

    @Test
    void intendedDeviceCanDownload() throws Exception {
        StoredFileInfo file = storeTestFile();

        authenticateDevice(10L, 4L);

        var response = controller.downloadFile(
                file.getFileId(),
                "Bearer test-credential",
                INSTALLATION_ID
        );

        assertEquals(HttpStatus.OK, response.getStatusCode());

        Resource resource = assertInstanceOf(
                Resource.class,
                response.getBody()
        );

        try (InputStream input = resource.getInputStream()) {
            assertArrayEquals(
                    new byte[]{1, 2, 3},
                    input.readAllBytes()
            );
        }

        assertTrue(file.isDownloaded());
    }

    @Test
    void anotherDeviceCannotDownload() throws Exception {
        StoredFileInfo file = storeTestFile();

        authenticateDevice(11L, 4L);

        var response = controller.downloadFile(
                file.getFileId(),
                "Bearer test-credential",
                INSTALLATION_ID
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                response.getStatusCode()
        );

        assertFalse(file.isDownloaded());
    }

    @Test
    void anotherOwnerCannotDownload() throws Exception {
        StoredFileInfo file = storeTestFile();

        authenticateDevice(10L, 5L);

        var response = controller.downloadFile(
                file.getFileId(),
                "Bearer test-credential",
                INSTALLATION_ID
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                response.getStatusCode()
        );

        assertFalse(file.isDownloaded());
    }

    @Test
    void repeatedDownloadIsRejected() throws Exception {
        StoredFileInfo file = storeTestFile();

        authenticateDevice(10L, 4L);

        var first = controller.downloadFile(
                file.getFileId(),
                "Bearer test-credential",
                INSTALLATION_ID
        );

        var second = controller.downloadFile(
                file.getFileId(),
                "Bearer test-credential",
                INSTALLATION_ID
        );

        assertEquals(HttpStatus.OK, first.getStatusCode());
        assertEquals(HttpStatus.GONE, second.getStatusCode());
    }

    @Test
    void expiredFileCannotBeDownloaded() throws Exception {
        StoredFileInfo file = storeTestFile();

        ReflectionTestUtils.setField(
                file,
                "createdAt",
                Instant.now().minusSeconds(901)
        );

        authenticateDevice(10L, 4L);

        var response = controller.downloadFile(
                file.getFileId(),
                "Bearer test-credential",
                INSTALLATION_ID
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                response.getStatusCode()
        );

        assertFalse(file.isDownloaded());
    }

    @Test
    void obsoleteFileCommandsAreRejected() {
        SessionPermissionService permissions =
                new SessionPermissionService();

        for (String action : new String[]{
                ACTION_FILE_DOWNLOAD,
                "FILE_START",
                "FILE_CHUNK",
                "FILE_END"
        }) {
            assertFalse(
                    permissions.isCommandAllowed(
                            PROFILE_PERSONAL,
                            action
                    ),
                    action
            );
        }
    }

    @Test
    void existingControlCommandsRemainAllowed() {
        SessionPermissionService permissions =
                new SessionPermissionService();

        for (String action : new String[]{
                ACTION_MOUSE_MOVE,
                ACTION_MOUSE_CLICK,
                ACTION_KEY_PRESS,
                ACTION_KEY_RELEASE,
                ACTION_FILE_PAUSE,
                ACTION_FILE_RESUME,
                ACTION_FILE_CANCEL
        }) {
            assertTrue(
                    permissions.isCommandAllowed(
                            PROFILE_PERSONAL,
                            action
                    ),
                    action
            );
        }
    }
}