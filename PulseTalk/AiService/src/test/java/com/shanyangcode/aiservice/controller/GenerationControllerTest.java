package com.shanyangcode.aiservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.aiservice.ai.AiChatService;
import com.shanyangcode.common.exception.GlobalExceptionHandler;
import com.shanyangcode.common.model.dto.AiGeneration;
import com.shanyangcode.common.model.dto.ChatRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GenerationControllerTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final AiChatService chats = mock(AiChatService.class);
    private final ChatRequest input = new ChatRequest();
    private final AiGeneration job = new AiGeneration(456L, 2, input, List.of(new AiGeneration.Turn("上一问","上一答")));
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void prepare() {
        input.setSessionId(12L);
        input.setUserId(34L);
        input.setPrompt("继续");
        ValueOperations<String,String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.getAndDelete("ai:grant:test")).thenReturn(job.grant()).thenReturn(null);
        mvc = MockMvcBuilders.standaloneSetup(new GenerationController(redis, chats))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private String stream() throws Exception {
        var request = post("/api/internal/ai/generate").contentType("application/json")
                .header("X-Generation-Grant", "test").content(new ObjectMapper().writeValueAsBytes(job));
        var result = mvc.perform(request).andExpect(request().asyncStarted()).andReturn();
        result.getAsyncResult(5000);
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void streamsOnlyTheVisibleAnswerAndConsumesGrantOnce() throws Exception {
        when(chats.generate(34L, input, job.history())).thenReturn(Flux.just("第一段", "第二段"));
        String sse = stream();
        assertTrue(sse.contains("第一段") && sse.indexOf("第二段") > sse.indexOf("第一段"));
        assertTrue(sse.contains("\"done\":true"));
        assertFalse(sse.contains("上一问"));
        mvc.perform(post("/api/internal/ai/generate").contentType("application/json")
                .header("X-Generation-Grant", "test").content(new ObjectMapper().writeValueAsBytes(job)))
                .andExpect(status().isForbidden());
        verify(chats, times(1)).generate(34L, input, job.history());
    }

    @Test
    void forwardsImageBytesAndCommittedHistoryForAuthorizedActor() throws Exception {
        input.setImage(new byte[]{1,2,3});
        when(chats.generate(eq(34L), any(), eq(job.history()))).thenReturn(Flux.just("图中的细节"));
        String sse = stream();
        assertTrue(sse.contains("图中的细节") && sse.contains("\"done\":true"));
        var request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chats).generate(eq(34L), request.capture(), eq(job.history()));
        assertArrayEquals(input.getImage(),request.getValue().getImage());
    }

    @Test
    void rejectsTamperedAccountBeforeResolvingSettings() throws Exception {
        input.setUserId(35L);
        mvc.perform(post("/api/internal/ai/generate").contentType("application/json")
                .header("X-Generation-Grant", "test").content(new ObjectMapper().writeValueAsBytes(job)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(chats);
    }

    @Test
    void suppressesProviderErrorDetailsAndAvoidsSuccessMarker() throws Exception {
        when(chats.generate(34L, input, job.history())).thenReturn(Flux.error(new IllegalStateException("private diagnostic")));
        String sse = stream();
        assertTrue(sse.contains("\"error\":true"));
        assertFalse(sse.contains("\"done\"") || sse.contains("private diagnostic"));
    }
}
