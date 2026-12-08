package com.remote.support.service;

import com.remote.common.crypto.SharedCryptoService;
import com.remote.core.model.User;
import com.remote.support.model.SupportChatMessage;
import com.remote.support.model.SupportFileTransfer;
import com.remote.support.model.SupportFileTransferStatus;
import com.remote.support.model.SupportSession;
import com.remote.support.model.SupportSessionStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(
        named = "REMODESK_TEST_DB_URL",
        matches = ".+"
)
class SupportPersistenceIntegrationTests {

    private static LocalContainerEntityManagerFactoryBean factory;
    private static EntityManagerFactory emf;

    @BeforeAll
    static void initializeDatabase() throws Exception {
        String url = System.getenv("REMODESK_TEST_DB_URL");

        assertTrue(url.matches(
                "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/remodesk_test"
        ));

        var dataSource = new DriverManagerDataSource(
                url,
                "remodesk_test",
                System.getenv("REMODESK_TEST_DB_PASSWORD")
        );

        try (var connection = dataSource.getConnection()) {
            assertEquals("remodesk_test", connection.getCatalog());
        }

        factory = new LocalContainerEntityManagerFactoryBean();

        factory.setDataSource(dataSource);
        factory.setPackagesToScan("com.remote");
        factory.setPersistenceUnitName("remodesk-support-test");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());

        factory.setJpaPropertyMap(Map.of(
                "hibernate.hbm2ddl.auto", "create-drop",
                "hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl"
        ));

        factory.afterPropertiesSet();

        emf = factory.getObject();

        assertNotNull(emf);
    }

    @AfterAll
    static void closeDatabase() {
        if (factory != null) {
            factory.destroy();
        }
    }

    @Test
    void maximumLengthEncryptedMessageIsPersisted() {
        byte[] key = new byte[32];

        new SecureRandom().nextBytes(key);

        var crypto = new SharedCryptoService(
                Base64.getEncoder().encodeToString(key)
        );

        String plain = "\u6F22".repeat(2000);
        String encrypted = crypto.encryptText(plain);

        assertEquals(8040, encrypted.length());

        Long messageId;

        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();

            SupportSession session = createSession(em, "100001");

            SupportChatMessage message = new SupportChatMessage();

            message.setSupportSession(session);
            message.setSender(session.getClient());
            message.setMessage(encrypted);

            em.persist(message);
            em.getTransaction().commit();

            messageId = message.getId();
        }

        try (EntityManager em = emf.createEntityManager()) {
            SupportChatMessage saved =
                    em.find(SupportChatMessage.class, messageId);

            assertNotNull(saved);
            assertNotEquals(plain, saved.getMessage());
            assertEquals(encrypted, saved.getMessage());
            assertEquals(plain, crypto.decryptText(saved.getMessage()));
        }
    }

    @Test
    void acceptedFileCannotBeOverwrittenByConcurrentRejection() {
        Long fileId = createPendingFile("100002");

        verifyConcurrentDecision(
                fileId,
                true,
                SupportFileTransferStatus.ACCEPTED
        );
    }

    @Test
    void rejectedFileCannotBeOverwrittenByConcurrentAcceptance() {
        Long fileId = createPendingFile("100003");

        verifyConcurrentDecision(
                fileId,
                false,
                SupportFileTransferStatus.REJECTED
        );
    }

    private void verifyConcurrentDecision(
            Long fileId,
            boolean acceptFirst,
            SupportFileTransferStatus expectedStatus
    ) {
        long initialVersion;

        try (
                EntityManager first = emf.createEntityManager();
                EntityManager second = emf.createEntityManager()
        ) {
            first.getTransaction().begin();
            second.getTransaction().begin();

            SupportFileTransfer firstFile =
                    first.find(SupportFileTransfer.class, fileId);

            SupportFileTransfer secondFile =
                    second.find(SupportFileTransfer.class, fileId);

            assertEquals(
                    SupportFileTransferStatus.PENDING,
                    firstFile.getStatus()
            );

            assertEquals(
                    SupportFileTransferStatus.PENDING,
                    secondFile.getStatus()
            );

            initialVersion = firstFile.getDecisionVersion();

            assertEquals(
                    initialVersion,
                    secondFile.getDecisionVersion()
            );

            if (acceptFirst) {
                firstFile.accept();
                secondFile.reject();
            } else {
                firstFile.reject();
                secondFile.accept();
            }

            first.getTransaction().commit();

            assertThrows(
                    OptimisticLockException.class,
                    second::flush
            );

            second.getTransaction().rollback();
        }

        try (EntityManager em = emf.createEntityManager()) {
            SupportFileTransfer saved =
                    em.find(SupportFileTransfer.class, fileId);

            assertEquals(expectedStatus, saved.getStatus());
            assertEquals(
                    initialVersion + 1,
                    saved.getDecisionVersion()
            );

            assertNotNull(saved.getDecidedAt());
        }
    }

    private Long createPendingFile(String code) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();

            SupportSession session = createSession(em, code);

            SupportFileTransfer file = new SupportFileTransfer();

            file.setSupportSession(session);
            file.setSender(session.getOperator());
            file.setRecipient(session.getClient());
            file.setOriginalFilename("test.txt");
            file.setContentType("text/plain");
            file.setSizeBytes(3L);
            file.setFileData(new byte[]{1, 2, 3});
            file.setStatus(SupportFileTransferStatus.PENDING);

            em.persist(file);
            em.getTransaction().commit();

            return file.getId();
        }
    }

    private SupportSession createSession(
            EntityManager em,
            String code
    ) {
        User operator = createUser(
                em, "operator-" + code + "@example.test"
        );

        User client = createUser(
                em, "client-" + code + "@example.test"
        );

        SupportSession session = new SupportSession();

        session.setSessionCode(code);
        session.setTitle("Integration test");
        session.setOperator(operator);
        session.setClient(client);
        session.setStatus(SupportSessionStatus.ACTIVE);

        em.persist(session);

        return session;
    }

    private User createUser(EntityManager em, String email) {
        User user = new User();

        user.setEmail(email);
        user.setDisplayName("Integration test user");
        user.setPasswordHash("test-only");

        em.persist(user);

        return user;
    }

    @Test
    void disablingScreenSharingCannotBeOverwrittenByStaleControlApproval() {
        verifyPermissionRevocation(
                "100004",
                false,
                SupportSessionStatus.ACTIVE
        );
    }

    @Test
    void finishedSessionCannotBeOverwrittenByStaleControlApproval() {
        verifyPermissionRevocation(
                "100005",
                true,
                SupportSessionStatus.FINISHED
        );
    }

    private void verifyPermissionRevocation(
            String code,
            boolean finishSession,
            SupportSessionStatus expectedStatus
    ) {
        Long sessionId;

        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();

            SupportSession session = createSession(em, code);

            session.setScreenSharing(true);
            session.setControlRequested(true);
            session.setControlRequestedAt(java.time.Instant.now());
            session.setControlAllowed(false);

            em.getTransaction().commit();

            sessionId = session.getId();
        }

        long initialVersion;

        try (
                EntityManager clientTransaction =
                        emf.createEntityManager();

                EntityManager staleTransaction =
                        emf.createEntityManager()
        ) {
            clientTransaction.getTransaction().begin();
            staleTransaction.getTransaction().begin();

            SupportSession current = clientTransaction.find(
                    SupportSession.class, sessionId
            );

            SupportSession stale = staleTransaction.find(
                    SupportSession.class, sessionId
            );

            initialVersion = current.getPermissionVersion();

            assertEquals(
                    initialVersion,
                    stale.getPermissionVersion()
            );

            assertTrue(stale.isScreenSharing());
            assertTrue(stale.isControlRequested());
            assertFalse(stale.isControlAllowed());

            stale.setControlAllowed(true);
            stale.setControlAllowedAt(java.time.Instant.now());

            if (finishSession) {
                current.finish();
            } else {
                current.setScreenSharing(false);
                current.setControlRequested(false);
                current.setControlAllowed(false);
                current.setControlRequestedAt(null);
                current.setControlAllowedAt(null);
            }

            clientTransaction.getTransaction().commit();

            assertThrows(
                    OptimisticLockException.class,
                    staleTransaction::flush
            );

            staleTransaction.getTransaction().rollback();
        }

        try (EntityManager em = emf.createEntityManager()) {
            SupportSession saved = em.find(
                    SupportSession.class, sessionId
            );

            assertEquals(expectedStatus, saved.getStatus());

            assertEquals(
                    initialVersion + 1,
                    saved.getPermissionVersion()
            );

            assertFalse(saved.isScreenSharing());
            assertFalse(saved.isControlRequested());
            assertFalse(saved.isControlAllowed());

            assertNull(saved.getControlRequestedAt());
            assertNull(saved.getControlAllowedAt());

            if (finishSession) {
                assertNotNull(saved.getFinishedAt());
            }
        }
    }
}
