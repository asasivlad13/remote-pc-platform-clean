package com.remote.support.service;

import com.remote.common.crypto.SharedCryptoService;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.support.model.SupportChatMessage;
import com.remote.support.model.SupportFileTransfer;
import com.remote.support.model.SupportFileTransferStatus;
import com.remote.support.model.SupportSession;
import com.remote.support.model.SupportSessionStatus;
import com.remote.support.repository.SupportChatMessageRepository;
import com.remote.support.repository.SupportFileTransferRepository;
import com.remote.support.repository.SupportSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SupportCommunicationSecurityTests {

    private static final String OPERATOR = "operator@example.test";
    private static final String CLIENT = "client@example.test";
    private static final String STRANGER = "stranger@example.test";
    private static final String CODE = "123456";
    private static final Long FILE_ID = 50L;

    private SupportChatMessageRepository messages;
    private SupportFileTransferRepository transfers;
    private SupportSessionRepository sessions;
    private UserRepository users;
    private SharedCryptoService crypto;

    private SupportChatService chat;
    private SupportFileTransferService files;

    private User operator;
    private User client;
    private SupportSession session;
    private SupportFileTransfer file;

    @BeforeEach
    void setUp() {
        messages = mock(SupportChatMessageRepository.class);
        transfers = mock(SupportFileTransferRepository.class);
        sessions = mock(SupportSessionRepository.class);
        users = mock(UserRepository.class);
        crypto = mock(SharedCryptoService.class);

        chat = new SupportChatService(
                messages, sessions, users, crypto
        );

        files = new SupportFileTransferService(
                transfers, sessions, users, crypto
        );

        operator = user(1L, OPERATOR);
        client = user(2L, CLIENT);

        user(3L, STRANGER);

        session = new SupportSession();
        session.setId(100L);
        session.setSessionCode(CODE);
        session.setOperator(operator);
        session.setClient(client);
        session.setStatus(SupportSessionStatus.ACTIVE);

        when(sessions.findBySessionCode(CODE))
                .thenReturn(Optional.of(session));

        file = new SupportFileTransfer();
        file.setId(FILE_ID);
        file.setSupportSession(session);
        file.setSender(operator);
        file.setRecipient(client);
        file.setOriginalFilename("document.txt");
        file.setContentType("text/plain");
        file.setSizeBytes(10L);
        file.setFileData(new byte[]{1, 2, 3});
        file.setStatus(SupportFileTransferStatus.PENDING);

        when(transfers.findById(FILE_ID))
                .thenReturn(Optional.of(file));

        when(transfers.save(file)).thenReturn(file);
    }

    @Test
    void participantsCanReadChatHistoryAfterSessionEnds() {
        session.setStatus(SupportSessionStatus.FINISHED);

        when(messages.findBySupportSessionOrderByCreatedAt(session))
                .thenReturn(List.of());

        assertTrue(chat.getMessages(OPERATOR, CODE).isEmpty());
        assertTrue(chat.getMessages(CLIENT, CODE).isEmpty());

        verify(messages, times(2))
                .findBySupportSessionOrderByCreatedAt(session);
    }

    @Test
    void strangerCannotReadChat() {
        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> chat.getMessages(STRANGER, CODE)
        );

        assertEquals(
                "Нет доступа к чату этой сессии",
                exception.getMessage()
        );

        verifyNoInteractions(messages, crypto);
    }

    @Test
    void strangerCannotSendChatMessage() {
        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> chat.sendMessage(STRANGER, CODE, "Message")
        );

        assertEquals(
                "Нет доступа к чату этой сессии",
                exception.getMessage()
        );

        verifyNoInteractions(messages, crypto);
    }

    @Test
    void finishedSessionCannotReceiveNewChatMessages() {
        session.setStatus(SupportSessionStatus.FINISHED);

        assertThrows(
                IllegalArgumentException.class,
                () -> chat.sendMessage(OPERATOR, CODE, "Message")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> chat.sendMessage(CLIENT, CODE, "Message")
        );

        verifyNoInteractions(messages, crypto);
    }

    @Test
    void chatMessageIsEncryptedBeforeSaving() {
        when(crypto.encryptText("Test message"))
                .thenReturn("encrypted-message");

        when(crypto.decryptText("encrypted-message"))
                .thenReturn("Test message");

        when(messages.save(any(SupportChatMessage.class)))
                .thenAnswer(invocation -> {
                    SupportChatMessage saved = invocation.getArgument(0);

                    assertEquals(
                            "encrypted-message",
                            saved.getMessage()
                    );

                    assertSame(client, saved.getSender());
                    assertSame(session, saved.getSupportSession());

                    saved.setId(1L);

                    return saved;
                });

        var result = chat.sendMessage(
                CLIENT, CODE, "  Test message  "
        );

        assertEquals("Test message", result.message());
        assertEquals(2L, result.senderId());

        verify(crypto).encryptText("Test message");
        verify(crypto).decryptText("encrypted-message");
        verify(messages).save(any(SupportChatMessage.class));
    }

    @Test
    void strangerCannotListSupportFiles() {
        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> files.getFiles(STRANGER, CODE)
        );

        assertEquals(
                "Нет доступа к этой сессии техподдержки",
                exception.getMessage()
        );

        verifyNoInteractions(transfers, crypto);
    }

    @Test
    void clientCannotUploadOperatorFile() {
        var upload = new MockMultipartFile(
                "file",
                "document.txt",
                "text/plain",
                new byte[]{1, 2, 3}
        );

        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> files.uploadFromOperator(CLIENT, CODE, upload)
        );

        assertEquals(
                "Только оператор может отправлять файлы",
                exception.getMessage()
        );

        verifyNoInteractions(transfers, crypto);
    }

    @Test
    void fileCannotBeAccessedThroughAnotherSessionCode() {
        String anotherCode = "654321";

        assertThrows(
                IllegalArgumentException.class,
                () -> files.accept(CLIENT, anotherCode, FILE_ID)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> files.reject(CLIENT, anotherCode, FILE_ID)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> files.download(CLIENT, anotherCode, FILE_ID)
        );

        assertEquals(
                SupportFileTransferStatus.PENDING,
                file.getStatus()
        );

        verify(transfers, never()).save(any());
        verifyNoInteractions(crypto);
    }

    @Test
    void senderCannotAcceptOrRejectOwnFile() {
        assertThrows(
                IllegalArgumentException.class,
                () -> files.accept(OPERATOR, CODE, FILE_ID)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> files.reject(OPERATOR, CODE, FILE_ID)
        );

        assertEquals(
                SupportFileTransferStatus.PENDING,
                file.getStatus()
        );

        verify(transfers, never()).save(any());
    }

    @Test
    void recipientCannotDownloadPendingOrRejectedFile() {
        assertThrows(
                IllegalArgumentException.class,
                () -> files.download(CLIENT, CODE, FILE_ID)
        );

        file.setStatus(SupportFileTransferStatus.REJECTED);

        assertThrows(
                IllegalArgumentException.class,
                () -> files.download(CLIENT, CODE, FILE_ID)
        );

        verifyNoInteractions(crypto);
    }

    @Test
    void recipientCanAcceptPendingFileOnlyOnce() {
        var result = files.accept(CLIENT, CODE, FILE_ID);

        assertEquals("ACCEPTED", result.status());

        assertEquals(
                SupportFileTransferStatus.ACCEPTED,
                file.getStatus()
        );

        assertNotNull(file.getDecidedAt());

        assertThrows(
                IllegalArgumentException.class,
                () -> files.accept(CLIENT, CODE, FILE_ID)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> files.reject(CLIENT, CODE, FILE_ID)
        );

        verify(transfers).save(file);
    }

    @Test
    void recipientCanRejectPendingFileOnlyOnce() {
        var result = files.reject(CLIENT, CODE, FILE_ID);

        assertEquals("REJECTED", result.status());

        assertEquals(
                SupportFileTransferStatus.REJECTED,
                file.getStatus()
        );

        assertNotNull(file.getDecidedAt());

        assertThrows(
                IllegalArgumentException.class,
                () -> files.accept(CLIENT, CODE, FILE_ID)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> files.reject(CLIENT, CODE, FILE_ID)
        );

        verify(transfers).save(file);
    }

    @Test
    void strangerCannotDownloadAcceptedFile() {
        file.setStatus(SupportFileTransferStatus.ACCEPTED);

        assertThrows(
                IllegalArgumentException.class,
                () -> files.download(STRANGER, CODE, FILE_ID)
        );

        verifyNoInteractions(crypto);
    }

    private User user(Long id, String username) {
        User user = mock(User.class);

        when(user.getId()).thenReturn(id);
        when(user.getUsername()).thenReturn(username);

        when(users.findByUsername(username))
                .thenReturn(Optional.of(user));

        return user;
    }

    @Test
    void maximumLengthChatMessagesFitEncryptedStorage() throws Exception {
        byte[] key = new byte[32];

        new java.security.SecureRandom().nextBytes(key);

        SharedCryptoService realCrypto = new SharedCryptoService(
                java.util.Base64.getEncoder().encodeToString(key)
        );

        SupportChatService realChat = new SupportChatService(
                messages, sessions, users, realCrypto
        );

        try (var factory =
                     jakarta.validation.Validation.buildDefaultValidatorFactory()) {

            var validator = factory.getValidator();

            int columnLength = SupportChatMessage.class
                    .getDeclaredField("message")
                    .getAnnotation(jakarta.persistence.Column.class)
                    .length();

            when(messages.save(any(SupportChatMessage.class)))
                    .thenAnswer(invocation -> {
                        SupportChatMessage saved =
                                invocation.getArgument(0);

                        assertTrue(
                                validator.validateProperty(
                                        saved, "message"
                                ).isEmpty()
                        );

                        assertTrue(
                                saved.getMessage().length() <= columnLength
                        );

                        saved.setId(1L);

                        return saved;
                    });

            String[] samples = {
                    "A".repeat(2000),
                    "\u0416".repeat(2000),
                    "\u6F22".repeat(2000),
                    "\uD83D\uDE00".repeat(1000)
            };

            for (String plain : samples) {
                String encrypted = realCrypto.encryptText(plain);

                assertEquals(2000, plain.length());
                assertTrue(encrypted.length() > 2000);
                assertTrue(encrypted.length() <= columnLength);
                assertEquals(plain, realCrypto.decryptText(encrypted));

                var result = realChat.sendMessage(
                        CLIENT, CODE, plain
                );

                assertEquals(plain, result.message());
            }

            verify(messages, times(samples.length))
                    .save(any(SupportChatMessage.class));
        }
    }

    @Test
    void chatMessageLimitRemainsTwoThousandCharacters() {
        String tooLong = "A".repeat(2001);

        try (var factory =
                     jakarta.validation.Validation.buildDefaultValidatorFactory()) {

            var validator = factory.getValidator();

            var validRequest =
                    new com.remote.support.dto.SupportChatMessageRequest(
                            "A".repeat(2000)
                    );

            var invalidRequest =
                    new com.remote.support.dto.SupportChatMessageRequest(
                            tooLong
                    );

            assertTrue(
                    validator.validate(validRequest).isEmpty()
            );

            assertFalse(
                    validator.validate(invalidRequest).isEmpty()
            );
        }

        assertThrows(
                IllegalArgumentException.class,
                () -> chat.sendMessage(CLIENT, CODE, tooLong)
        );

        verifyNoInteractions(messages, crypto);
    }

    @Test
    void blockedExtensionsAreIndependentOfSystemLocale() {
        var originalLocale = java.util.Locale.getDefault();

        try {
            java.util.Locale.setDefault(
                    java.util.Locale.forLanguageTag("tr-TR")
            );

            var upload = new MockMultipartFile(
                    "file",
                    "installer.MSI",
                    "application/octet-stream",
                    new byte[]{1, 2, 3}
            );

            var exception = assertThrows(
                    IllegalArgumentException.class,
                    () -> files.uploadFromOperator(
                            OPERATOR, CODE, upload
                    )
            );

            assertEquals(
                    "Файлы этого типа запрещены к передаче",
                    exception.getMessage()
            );

            verifyNoInteractions(transfers, crypto);

        } finally {
            java.util.Locale.setDefault(originalLocale);
        }
    }

    @Test
    void oversizedFilenameIsRejectedBeforeEncryption() {
        var upload = new MockMultipartFile(
                "file",
                "a".repeat(252) + ".txt",
                "text/plain",
                new byte[]{1, 2, 3}
        );

        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> files.uploadFromOperator(
                        OPERATOR, CODE, upload
                )
        );

        assertEquals(
                "Некорректное имя файла",
                exception.getMessage()
        );

        verifyNoInteractions(transfers, crypto);
    }

    @Test
    void oversizedContentTypeIsRejectedBeforeEncryption() {
        var upload = new MockMultipartFile(
                "file",
                "document.txt",
                "application/" + "a".repeat(100),
                new byte[]{1, 2, 3}
        );

        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> files.uploadFromOperator(
                        OPERATOR, CODE, upload
                )
        );

        assertEquals(
                "Некорректный тип файла",
                exception.getMessage()
        );

        verifyNoInteractions(transfers, crypto);
    }

    @Test
    void acceptedFileCanBeDownloadedWithoutDataLoss() {
        byte[] key = new byte[32];

        new java.security.SecureRandom().nextBytes(key);

        var realCrypto = new SharedCryptoService(
                java.util.Base64.getEncoder().encodeToString(key)
        );

        var realFiles = new SupportFileTransferService(
                transfers, sessions, users, realCrypto
        );

        byte[] original = new byte[4096];

        new java.security.SecureRandom().nextBytes(original);

        var upload = new MockMultipartFile(
                "file",
                "document.bin",
                "application/octet-stream",
                original
        );

        var stored =
                new java.util.concurrent.atomic.AtomicReference<
                        SupportFileTransfer>();

        when(transfers.save(any(SupportFileTransfer.class)))
                .thenAnswer(invocation -> {
                    SupportFileTransfer saved =
                            invocation.getArgument(0);

                    saved.setId(FILE_ID);
                    stored.set(saved);

                    return saved;
                });

        var uploaded = realFiles.uploadFromOperator(
                OPERATOR, CODE, upload
        );

        assertEquals("PENDING", uploaded.status());
        assertEquals((long) original.length, uploaded.sizeBytes());

        SupportFileTransfer saved = stored.get();

        assertNotNull(saved);

        assertFalse(
                java.util.Arrays.equals(
                        original, saved.getFileData()
                )
        );

        assertEquals(
                original.length + 28,
                saved.getFileData().length
        );

        assertSame(operator, saved.getSender());
        assertSame(client, saved.getRecipient());

        when(transfers.findById(FILE_ID))
                .thenReturn(Optional.of(saved));

        assertThrows(
                IllegalArgumentException.class,
                () -> realFiles.download(CLIENT, CODE, FILE_ID)
        );

        var accepted = realFiles.accept(CLIENT, CODE, FILE_ID);

        assertEquals("ACCEPTED", accepted.status());

        var downloaded = realFiles.download(
                CLIENT, CODE, FILE_ID
        );

        assertEquals(200, downloaded.getStatusCode().value());

        assertArrayEquals(original, downloaded.getBody());

        assertEquals(
                "attachment; filename*=UTF-8''document.bin",
                downloaded.getHeaders().getFirst(
                        org.springframework.http.HttpHeaders.CONTENT_DISPOSITION
                )
        );

        verifyNoInteractions(crypto);
    }
}
