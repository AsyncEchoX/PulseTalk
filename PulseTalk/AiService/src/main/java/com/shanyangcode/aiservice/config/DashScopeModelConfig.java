package com.shanyangcode.aiservice.config;

import java.time.Duration;
import java.util.List;


import com.shanyangcode.aiservice.Monitor.AiModelMonitorListener;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration
public class DashScopeModelConfig {

    @Value("${langchain4j.community.dashscope.chat-model.api-key}")
    private String apiKey;

    @Value("${langchain4j.community.dashscope.chat-model.model-name}")
    private String modelName;

    @Value("${qwen.base-url}")
    private String baseUrl;

    @Resource
    private AiModelMonitorListener aiModelMonitorListener;

    @Bean
    @Primary
    public ChatModel chatModel() {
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
    @Primary
    public StreamingChatModel streamingChatModel() {
        return OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .timeout(Duration.ofSeconds(110))
                .apiKey(apiKey)
                .modelName(modelName)
                .listeners(List.of(aiModelMonitorListener))
                .build();
    }
}
