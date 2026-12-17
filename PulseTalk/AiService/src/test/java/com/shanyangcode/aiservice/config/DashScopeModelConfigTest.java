package com.shanyangcode.aiservice.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.aiservice.Monitor.AiModelMetricsCollector;
import com.shanyangcode.aiservice.Monitor.AiModelMonitorListener;
import com.shanyangcode.aiservice.Monitor.MonitorContext;
import com.shanyangcode.aiservice.Monitor.MonitorContextHolder;
import com.shanyangcode.aiservice.ai.AiChatService;
import com.shanyangcode.aiservice.job.RagDataLoader;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.model.ModelDisabledException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.StandardEnvironment;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DashScopeModelConfigTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> {
                var sources = context.getEnvironment().getPropertySources();
                sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                new ConfigDataApplicationContextInitializer().initialize(context);
            })
            .withUserConfiguration(DashScopeModelConfig.class, AiModelMonitorListener.class, AiModelMetricsCollector.class)
            .withBean(SimpleMeterRegistry.class);

    @ParameterizedTest
    @CsvSource({"local,,shared", "local,'',shared", "local,'   ',shared",
            "local,your_qwen_api_key_here,shared", "prod,' project ',project"})
    void sendsSelectedCredentialToChatStreamingAndEmbeddings(String profile, String projectKey, String expected)
            throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<String> headers = new CopyOnWriteArrayList<>();
        List<JsonNode> requests = new CopyOnWriteArrayList<>();
        server.createContext("/", exchange -> {
            headers.add(exchange.getRequestHeaders().getFirst("Authorization"));
            JsonNode request = new ObjectMapper().readTree(exchange.getRequestBody());
            requests.add(request);
            boolean stream = request.path("stream").asBoolean();
            String response;
            if (request.has("input")) {
                response = """
                        {"output":{"embeddings":[{"text_index":0,"embedding":[0.25,0.5]}]},"usage":{"total_tokens":2}}
                        """;
            } else if (stream) {
                response = """
                        data: {"model":"test","choices":[{"index":0,"delta":{"content":"ok"},"finish_reason":"stop"}]}

                        data: [DONE]

                        """;
            } else {
                response = """
                        {"model":"test","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}
                        """;
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", stream ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var local = runner.withPropertyValues("spring.profiles.active=" + profile, "DASHSCOPE_API_KEY=shared",
                    "QWEN_BASE_URL=" + url + "/v1", "QWEN_CHAT_MODEL=test",
                    "langchain4j.community.dashscope.embedding-model.base-url=" + url + "/api/v1");
            if (projectKey != null) local = local.withPropertyValues("QWEN_API_KEY=" + projectKey);
            local.run(context -> {
                var summary = new AiChatService().chatSummary(context.getBean(ChatModel.class));
                assertEquals("ok", summary.summarize("first-private-conversation"));
                assertEquals("ok", summary.summarize("unrelated-conversation"));
                assertFalse(requests.get(1).toString().contains("first-private-conversation"));
                assertFalse(requests.get(1).has("tools"));
                assertEquals("test", requests.get(1).path("model").asText());

                var result = new CompletableFuture<String>();
                context.getBean(StreamingChatModel.class).chat("stream", new StreamingChatResponseHandler() {
                    @Override public void onPartialResponse(String text) {}
                    @Override public void onCompleteResponse(ChatResponse response) {
                        result.complete(response.aiMessage().text());
                    }
                    @Override public void onError(Throwable error) { result.completeExceptionally(error); }
                });
                assertEquals("ok", result.get(5, TimeUnit.SECONDS));
                assertEquals(2, context.getBean(EmbeddingModel.class).embed("document").content().dimension());
                assertEquals("text-embedding-v4", requests.get(3).path("model").asText());
                assertEquals(4, headers.size());
                assertTrue(headers.stream().allMatch(header -> ("Bearer " + expected).equals(header)));
            });
        } finally {
            server.stop(0);
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void rejectedCredentialsAreNotPrintedOrExported(CapturedOutput output) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] body = """
                    {"error":{"code":"invalid_api_key","message":"Incorrect key: rejected-test-credential"}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(401, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        MonitorContextHolder.setContext(MonitorContext.builder().sessionId(1L).userId(10L).build());
        try {
            runner.withPropertyValues("DASHSCOPE_API_KEY=rejected-test-credential",
                    "QWEN_BASE_URL=http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                    .run(context -> {
                        assertThrows(AuthenticationException.class, () -> context.getBean(ChatModel.class).chat("test"));
                        var counter = context.getBean(SimpleMeterRegistry.class).get("ai_model_errors_total").counter();
                        assertEquals("AuthenticationException", counter.getId().getTag("error_message"));
                        assertFalse(output.getAll().contains("rejected-test-credential"));
                    });
        } finally {
            MonitorContextHolder.clearContext();
            server.stop(0);
        }
    }

    @Test
    void missingCredentialsDisableModelsAndSkipInitialImport() {
        var ingestor = mock(EmbeddingStoreIngestor.class);
        var store = mock(EmbeddingStoreConfig.class);
        runner.withPropertyValues("spring.profiles.active=local")
                .withUserConfiguration(RagDataLoader.class)
                .withInitializer(context -> {
                    context.getBeanFactory().registerSingleton("embeddingStoreIngestor", ingestor);
                    context.getBeanFactory().registerSingleton("storeConfig", store);
                })
                .run(context -> {
                    context.getBean(RagDataLoader.class).run();
                    verifyNoInteractions(ingestor, store);
                    assertThrows(ModelDisabledException.class, () -> context.getBean(ChatModel.class).chat("chat"));
                    assertThrows(ModelDisabledException.class, () -> context.getBean(EmbeddingModel.class).embed("doc"));
                    assertThrows(ModelDisabledException.class, () -> context.getBean(StreamingChatModel.class)
                            .chat("stream", mock(StreamingChatResponseHandler.class)));
                });
    }
}
