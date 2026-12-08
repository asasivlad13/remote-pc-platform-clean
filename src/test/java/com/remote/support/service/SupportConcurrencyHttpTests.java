package com.remote.support.service;

import com.remote.core.exception.GlobalExceptionHandler;
import com.remote.core.service.CurrentUserService;
import com.remote.support.controller.SupportFileTransferController;
import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SupportConcurrencyHttpTests {

    private static final String CLIENT = "client@example.test";
    private static final String CODE = "123456";
    private static final Long FILE_ID = 50L;

    private SupportFileTransferService files;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        files = mock(SupportFileTransferService.class);

        var currentUser = mock(CurrentUserService.class);

        when(currentUser.extractUsername(
                any(HttpServletRequest.class)
        )).thenReturn(CLIENT);

        var controller = new SupportFileTransferController(
                files, currentUser
        );

        mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void concurrentAcceptanceReturnsHttpConflict() throws Exception {
        when(files.accept(CLIENT, CODE, FILE_ID))
                .thenThrow(new OptimisticLockingFailureException(
                        "Concurrent file decision"
                ));

        String path = "/api/support/sessions/"
                + CODE + "/files/" + FILE_ID + "/accept";

        verifyConflict(path);

        verify(files).accept(CLIENT, CODE, FILE_ID);
    }

    @Test
    void concurrentRejectionReturnsHttpConflict() throws Exception {
        when(files.reject(CLIENT, CODE, FILE_ID))
                .thenThrow(new OptimisticLockException(
                        "Concurrent file decision"
                ));

        String path = "/api/support/sessions/"
                + CODE + "/files/" + FILE_ID + "/reject";

        verifyConflict(path);

        verify(files).reject(CLIENT, CODE, FILE_ID);
    }

    private void verifyConflict(String path) throws Exception {
        var result = mvc.perform(post(path))
                .andExpect(status().isConflict())
                .andReturn();

        var body = new ObjectMapper().readTree(
                result.getResponse().getContentAsByteArray()
        );

        assertEquals(409, body.get("status").asInt());
        assertEquals(
                "CONCURRENT_UPDATE",
                body.get("code").asString()
        );

        assertEquals(path, body.get("path").asString());
        assertFalse(body.get("message").asString().isBlank());

        assertFalse(
                body.get("message").asString()
                        .contains("Concurrent file decision")
        );
    }
}
