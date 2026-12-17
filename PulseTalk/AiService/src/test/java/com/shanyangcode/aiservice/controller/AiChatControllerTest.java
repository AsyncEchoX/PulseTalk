package com.shanyangcode.aiservice.controller;

import com.shanyangcode.aiservice.Monitor.MonitorContextHolder;
import com.shanyangcode.aiservice.ai.AiChatService;
import com.shanyangcode.aiservice.ai.ChatSummary;
import com.shanyangcode.aiservice.model.dto.KnowledgeRequest;
import com.shanyangcode.aiservice.modelsettings.ModelAccount;
import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.exception.GlobalExceptionHandler;
import com.shanyangcode.common.model.dto.ChatRequest;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.model.ModelDisabledException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import reactor.core.publisher.Flux;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AiChatControllerTest {

    @Test
    void streamingReleasesCallerContextBeforeTheProviderFinishes() {
        var controller = new AiChatController();
        var chat = mock(AiChatService.class);
        ReflectionTestUtils.setField(controller, "aiChatService", chat);
        var account = mock(ModelAccount.class);
        ReflectionTestUtils.setField(controller, "account", account);
        when(account.require("live")).thenReturn(42L);
        var input = new ChatRequest();
        input.setUserId(99L);
        input.setSessionId(9L);
        input.setPrompt("test");
        when(chat.stream(42L, input)).thenReturn(Flux.concat(
                Flux.defer(() -> Flux.just(MonitorContextHolder.getContext().getSessionId().toString(),
                        MonitorContextHolder.getContext().getUserId().toString())),
                Flux.never()));
        var answers = new java.util.ArrayList<String>();
        var subscription = controller.streamChat(input, "live").subscribe(answers::add);
        try {
            assertEquals(java.util.List.of("9", "42"), answers);
            assertNull(MonitorContextHolder.getContext());
        } finally {
            subscription.dispose();
        }
    }

    @Test
    void ignoresBodyIdentityAndRejectsAnInvalidTokenWithoutCallingModels() throws Exception {
        var controller = new AiChatController();
        var chat = mock(AiChatService.class);
        var account = mock(ModelAccount.class);
        ReflectionTestUtils.setField(controller, "aiChatService", chat);
        ReflectionTestUtils.setField(controller, "account", account);
        when(account.require("live")).thenReturn(42L);
        when(account.require("expired")).thenThrow(new BusinessException(ErrorCode.NOT_LOGIN_ERROR));
        when(chat.chat(eq(42L), any())).thenReturn("verified");
        when(chat.chat(isNull(), any())).thenReturn("stateless");
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        String body = """
                {"sessionId":1,"userId":99,"prompt":"test"}
                """;
        mvc.perform(post("/api/ai/chat").contentType("application/json").content(body).header("Access-Token","live"))
                .andExpect(status().isOk()).andExpect(content().string("verified"));
        mvc.perform(post("/api/ai/chat").contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(content().string("stateless"));
        for (String endpoint : java.util.List.of("/api/ai/chat", "/api/ai/streamChat")) {
            mvc.perform(post(endpoint).contentType("application/json").content(body).header("Access-Token","expired"))
                    .andExpect(status().isUnauthorized());
        }
        verify(chat).chat(eq(42L), any());
        verify(chat).chat(isNull(), any());
        verifyNoMoreInteractions(chat);
    }

    @Test
    void redactsProviderErrorsAfterAStreamHasBegun() {
        var controller = new AiChatController();
        var chat = mock(AiChatService.class);
        ReflectionTestUtils.setField(controller, "aiChatService", chat);
        var request = new ChatRequest();
        request.setSessionId(10L);
        when(chat.stream(null, request)).thenReturn(Flux.concat(
                Flux.just("first"), Flux.error(new AuthenticationException("private-provider-data"))));
        var error = assertThrows(IllegalStateException.class, () -> controller.streamChat(request, null).blockLast());
        assertFalse(error.getMessage().contains("private-provider-data"));
        assertNull(error.getCause());
    }

    @Test
    void providerFailuresAreNeverSuccessfulAnswersOrSessionAuthErrors() throws Exception {
        AiChatController controller = new AiChatController();
        var chat = mock(AiChatService.class);
        var summary = mock(ChatSummary.class);
        ReflectionTestUtils.setField(controller, "aiChatService", chat);
        ReflectionTestUtils.setField(controller, "chatSummary", summary);
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        var error = new AuthenticationException("private-provider-data");
        when(chat.chat(isNull(), any())).thenThrow(error);
        when(summary.summarize("test")).thenThrow(error);
        when(summary.summarize("blank")).thenReturn("  ");
        when(summary.summarize("disabled")).thenThrow(new ModelDisabledException("disabled"));
        for (var request : java.util.List.of(
                post("/api/ai/chat").contentType("application/json").content("""
                        {"sessionId":1,"prompt":"test"}
                        """),
                post("/api/ai/chat").contentType("application/json").content("""
                        {"sessionId":1,"image":"AQID"}
                        """),
                get("/api/ai/summary").param("historyLog", "test"),
                post("/api/ai/summary").content("test"),
                post("/api/ai/summary").content("blank"))) {
            mvc.perform(request).andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.message").isNotEmpty())
                    .andExpect(content().string(not(containsString("private-provider-data"))));
        }
        mvc.perform(post("/api/ai/summary").content("disabled")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void blocksPathTraversalAndBlankInput(@TempDir Path tempDir) {
        AiChatController controller = new AiChatController();
        ReflectionTestUtils.setField(controller, "docsPath", tempDir.toString());

        KnowledgeRequest traversal = new KnowledgeRequest();
        traversal.setQuestion("Q");
        traversal.setAnswer("A");
        traversal.setSourceName("../escape.md");

        String res = controller.insertKnowledge(traversal);
        assertTrue(res.contains("非法"));
        assertFalse(Files.exists(tempDir.getParent().resolve("escape.md")));

        KnowledgeRequest blank = new KnowledgeRequest();
        blank.setQuestion(" ");
        blank.setAnswer("A");
        assertTrue(controller.insertKnowledge(blank).contains("不能为空"));
    }
}
