package com.shanyangcode.aiservice.config;

import com.shanyangcode.aiservice.Monitor.AiModelMonitorListener;
import dev.langchain4j.community.model.dashscope.QwenEmbeddingModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.DisabledChatModel;
import dev.langchain4j.model.chat.DisabledStreamingChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.embedding.DisabledEmbeddingModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;

@Configuration
public class DashScopeModelConfig {

    private final String apiKey;

    public DashScopeModelConfig(@Value("${langchain4j.community.dashscope.chat-model.api-key:}") String projectKey,
                                @Value("${DASHSCOPE_API_KEY:}") String sharedKey) {
        this.apiKey = resolveApiKey(projectKey, sharedKey);
    }

    public String defaultModel() { return modelName; }

    public boolean isConfigured() { return !apiKey.isEmpty(); }

    public static String resolveApiKey(String projectKey, String sharedKey) {
        // Existing .env.local files may contain the old example value.
        if (projectKey != null && !projectKey.isBlank() && !"your_qwen_api_key_here".equals(projectKey.strip())) {
            return projectKey.strip();
        }
        return sharedKey == null ? "" : sharedKey.strip();
    }

    @Value("${langchain4j.community.dashscope.chat-model.model-name}")
    private String modelName;

    @Value("${qwen.base-url}")
    private String baseUrl;

    @Resource
    private AiModelMonitorListener aiModelMonitorListener;

    @Bean
    public ChatModel chatModel() {
        if (apiKey.isEmpty()) return new DisabledChatModel();
        return OpenAiChatModel.builder()
                .maxRetries(0)
                .baseUrl(baseUrl)
                .timeout(Duration.ofSeconds(110))
                .apiKey(apiKey)
                .modelName(modelName)
                .listeners(List.of(aiModelMonitorListener))
                .build();
    }

    @Bean
    public StreamingChatModel streamingChatModel() {
        if (apiKey.isEmpty()) return new DisabledStreamingChatModel();
        return OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .timeout(Duration.ofSeconds(110))
                .apiKey(apiKey)
                .modelName(modelName)
                .listeners(List.of(aiModelMonitorListener))
                .build();
    }

    @Bean
    public EmbeddingModel embeddingModel(
            @Value("${langchain4j.community.dashscope.embedding-model.api-key:}") String override,
            @Value("${langchain4j.community.dashscope.embedding-model.model-name}") String embeddingModelName,
            @Value("${langchain4j.community.dashscope.embedding-model.base-url:}") String endpoint,
            @Value("${langchain4j.community.dashscope.embedding-model.dimension:}") Integer dimension) {
        String key = resolveApiKey(override, apiKey);
        if (key.isEmpty()) return new DisabledEmbeddingModel();
        return QwenEmbeddingModel.builder()
                .apiKey(key)
                .modelName(embeddingModelName)
                .baseUrl(endpoint)
                .dimension(dimension)
                .build();
    }
}
