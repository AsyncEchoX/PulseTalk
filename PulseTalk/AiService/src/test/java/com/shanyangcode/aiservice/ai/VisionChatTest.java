package com.shanyangcode.aiservice.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.common.model.dto.ChatRequest;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.store.memory.chat.InMemoryChatMemoryStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VisionChatTest {
    private final InMemoryChatMemoryStore store = new InMemoryChatMemoryStore();

    private VisionChat service(String url, String key) throws Exception {
        var model = OpenAiChatModel.builder().apiKey(key).baseUrl(url).modelName("qwen4-max")
                .timeout(Duration.ofSeconds(60)).maxRetries(0).build();
        var streaming = OpenAiStreamingChatModel.builder().apiKey(key).baseUrl(url).modelName("qwen4-max").build();
        return new VisionChat(model, streaming, store, new ClassPathResource("system-prompt/chat-bot.txt"));
    }

    private ChatRequest question() throws Exception {
        var request = new ChatRequest();
        request.setSessionId(123L);
        request.setUserId(42L);
        request.setPrompt("这张图片是什么颜色？只回答一个中文颜色词。");
        BufferedImage sample = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < 128; j++) for (int i = 0; i < 128; i++) sample.setRGB(i, j, 0x0000ff);
        var out = new ByteArrayOutputStream();
        ImageIO.write(sample, "png", out);
        request.setImage(out.toByteArray());
        return request;
    }

    @Test
    void sendsTextAndDataUriAndOnlyRemembersText() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<JsonNode> requests = new ArrayList<>();
        server.createContext("/v1/chat/completions", exchange -> {
            var json = new ObjectMapper().readTree(exchange.getRequestBody());
            requests.add(json);
            boolean stream = json.path("stream").asBoolean();
            String data = stream
                    ? "data: {\"model\":\"qwen4-max\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"蓝色\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                    : """
                    {"model":"qwen4-max","choices":[{"index":0,"message":{"role":"assistant","content":"蓝色"},"finish_reason":"stop"}]}
                    """;
            byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", stream ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var vision = service("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "test");
            var request = question();
            assertEquals("蓝色", vision.chat(request));
            var json = requests.get(0);
            assertEquals("qwen4-max", json.get("model").asText());
            var content = json.at("/messages/1/content");
            assertTrue(content.at("/0/image_url/url").asText().startsWith("data:image/png;base64,"));
            assertEquals(request.getPrompt(), content.at("/1/text").asText());
            var history = store.getMessages(123L);
            assertTrue(((UserMessage) history.get(0)).hasSingleText());
            assertEquals("蓝色", ((AiMessage) history.get(1)).text());
            request.setPrompt(null);
            assertEquals("蓝色", vision.stream(request).blockLast(Duration.ofSeconds(10)));
            assertTrue(requests.get(1).at("/messages/3/content/1/text").asText().contains("图片"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void invalidInputNeverCallsProvider() throws Exception {
        var service = service("http://127.0.0.1:1", "test");
        var request = question();
        request.setPrompt("杀");
        assertThrows(IllegalArgumentException.class, () -> service.chat(request));
        request.setPrompt("");
        request.setImage(new byte[50]);
        assertThrows(IllegalArgumentException.class, () -> service.chat(request));
        request.setImage(new byte[10 * 1024 * 1024 + 1]);
        assertThrows(IllegalArgumentException.class, () -> service.chat(request));
        assertTrue(store.getMessages(123L).isEmpty());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "PULSETALK_LIVE_VISION_TEST", matches = "true")
    void realModelReadsSyntheticBlueSquare() throws Exception {
        String endpoint = System.getenv().getOrDefault("QWEN_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1");
        var vision = service(endpoint, System.getenv("QWEN_API_KEY"));
        assertTrue(vision.chat(question()).contains("蓝"));
    }
}
