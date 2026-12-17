package com.shanyangcode.aiservice.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.aiservice.modelsettings.ModelProfile;
import com.shanyangcode.aiservice.modelsettings.ModelSettingsService;
import com.shanyangcode.aiservice.tool.EmailTool;
import com.shanyangcode.aiservice.tool.RagTool;
import com.shanyangcode.common.model.dto.AiGeneration;
import com.shanyangcode.common.model.dto.ChatRequest;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.store.memory.chat.InMemoryChatMemoryStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelRoutingTest {
    private record Call(String authorization, JsonNode body) {}

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final ModelSettingsService settings = mock(ModelSettingsService.class);
    private final ContentRetriever retriever = mock(ContentRetriever.class);
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private AiChatService service;
    private HttpServer server;
    private String endpoint;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            var body = new ObjectMapper().readTree(exchange.getRequestBody());
            var auth = exchange.getRequestHeaders().getFirst("Authorization");
            calls.add(new Call(auth, body));
            boolean reject = "Bearer test-rejected-key".equals(auth);
            boolean stream = body.path("stream").asBoolean() && !reject;
            String response = reject ? """
                    {"error":{"code":"invalid_api_key","message":"Invalid test-rejected-key"}}
                    """ : stream ? """
                    data: {"model":"test","choices":[{"index":0,"delta":{"content":"ok"},"finish_reason":"stop"}]}

                    data: [DONE]

                    """ : """
                    {"model":"test","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}
                    """;
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", stream ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(reject ? 401 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        var beans = context.getBeanFactory();
        beans.registerSingleton("chatModel", OpenAiChatModel.builder()
                .baseUrl(endpoint).apiKey("test-server-key").modelName("server").maxRetries(0).build());
        beans.registerSingleton("streamingChatModel", OpenAiStreamingChatModel.builder()
                .baseUrl(endpoint).apiKey("test-server-key").modelName("server").build());
        beans.registerSingleton("settings", settings);
        beans.registerSingleton("redisChatMemoryStore", new InMemoryChatMemoryStore());
        beans.registerSingleton("contentRetriever", retriever);
        beans.registerSingleton("emailTool", new EmailTool());
        beans.registerSingleton("ragTool", new RagTool());
        context.register(AiChatService.class, VisionChat.class);
        context.refresh();
        service = context.getBean(AiChatService.class);
    }

    @AfterEach
    void stop() {
        server.stop(0);
        context.close();
    }

    private void configure(long actor, String model, String key) {
        var profile = mock(ModelProfile.class); // Production endpoints are fixed, tests are always loopback.
        when(profile.baseUrl()).thenReturn(endpoint);
        when(profile.apiKey()).thenReturn(key);
        when(profile.model()).thenReturn(model);
        when(settings.find(actor)).thenReturn(Optional.of(profile));
    }

    private ChatRequest input(String prompt) {
        var request = new ChatRequest();
        request.setUserId(99L); // A caller-controlled identity must never drive selection.
        request.setSessionId(4L);
        request.setPrompt(prompt);
        return request;
    }

    @Test
    void isolatesModelsAndHistoryAcrossAccountsForTextAndImages() {
        configure(1L, "alpha", "test-first-key");
        configure(2L, "beta", "test-second-key");
        assertEquals("ok", service.chat(1L, input("first-private")));
        assertEquals("ok", service.stream(2L, input("second-private")).blockLast(TIMEOUT));

        var image = input("image-question");
        image.setImage(new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1,2,3,4,5,6,7,8,9});
        var prior = List.of(new AiGeneration.Turn("committed-question", "committed-answer"));
        assertEquals("ok", service.generate(1L, image, prior).blockLast(TIMEOUT));
        assertEquals("ok", service.chat(2L, image));
        assertEquals("ok", service.generate(1L, input("next-turn"), List.of()).blockLast(TIMEOUT));

        assertEquals(5, calls.size());
        for (int i = 0; i < calls.size(); i++) {
            var call = calls.get(i);
            boolean first = i % 2 == 0;
            assertEquals(first ? "Bearer test-first-key" : "Bearer test-second-key", call.authorization());
            assertEquals(first ? "alpha" : "beta", call.body().path("model").asText());
            assertFalse(call.body().has("tools"));
            String body = call.body().toString();
            assertFalse(body.contains(first ? "second-private" : "first-private"));
            assertTrue(body.contains(first ? "first-private" : "second-private"));
            assertEquals(i == 2 || i == 3, body.contains("data:image/jpeg;base64,"));
            assertEquals(i == 2, body.contains("committed-question"));
            assertEquals(i == 2, body.contains("committed-answer"));
        }
        verifyNoInteractions(retriever);
        verify(settings, never()).find(99L);
    }

    @Test
    void overlappingStreamsUseIndependentCredentialsOnTheSameSessionId() {
        configure(1L, "alpha", "test-first-key");
        configure(2L, "beta", "test-second-key");
        var responses = Flux.range(0, 8)
                .flatMap(i -> Flux.defer(() -> service.generate(i % 2 + 1,
                        input(i % 2 == 0 ? "first-private" : "second-private"), List.of()))
                        .subscribeOn(Schedulers.boundedElastic()))
                .collectList().block(TIMEOUT);
        assertEquals(8, responses.size());
        assertEquals(8, calls.size());
        for (var call : calls) {
            String body = call.body().toString();
            boolean first = body.contains("first-private");
            assertNotEquals(first, body.contains("second-private"));
            assertEquals(first ? "Bearer test-first-key" : "Bearer test-second-key", call.authorization());
            assertEquals(first ? "alpha" : "beta", call.body().path("model").asText());
        }
    }

    @Test
    void refreshesSettingsAndRestrictsServerToolsToAuthenticatedDefaultChat() {
        assertEquals("ok", service.chat(null, input("stateless")));
        verifyNoInteractions(settings, retriever);
        assertEquals("ok", service.generate(1L, input("default"), List.of()).blockLast(TIMEOUT));
        configure(1L, "alpha", "test-first-key");
        assertEquals("ok", service.chat(1L, input("first-private")));
        configure(1L, "new-model", "test-rotated-key");
        assertEquals("ok", service.stream(1L, input("updated")).blockLast(TIMEOUT));
        when(settings.find(1L)).thenReturn(Optional.empty());
        assertEquals("ok", service.chat(1L, input("reset")));

        assertEquals(List.of("Bearer test-server-key", "Bearer test-server-key", "Bearer test-first-key",
                "Bearer test-rotated-key", "Bearer test-server-key"), calls.stream().map(Call::authorization).toList());
        assertEquals("new-model", calls.get(3).body().path("model").asText());
        assertFalse(calls.get(0).body().has("tools"));
        assertTrue(calls.get(1).body().has("tools"));
        assertFalse(calls.get(1).body().toString().contains("stateless"));
        assertTrue(calls.get(4).body().has("tools"));
        assertFalse(calls.get(4).body().toString().contains("first-private"));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void rejectedKeyNeverUsesServerCredentialOrLogsProviderDiagnostics(CapturedOutput output) {
        configure(1L, "alpha", "test-rejected-key");
        assertThrows(AuthenticationException.class, () -> service.chat(1L, input("test")));
        assertThrows(RuntimeException.class, () -> service.generate(1L, input("retry"), List.of()).blockLast(TIMEOUT));
        assertEquals(2, calls.size());
        assertTrue(calls.stream().allMatch(call -> "Bearer test-rejected-key".equals(call.authorization())));
        assertFalse(output.getAll().contains("test-rejected-key"));
    }
}
