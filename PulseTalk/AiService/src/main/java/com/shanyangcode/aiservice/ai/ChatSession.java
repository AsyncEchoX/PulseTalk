package com.shanyangcode.aiservice.ai;

import com.shanyangcode.aiservice.modelsettings.ModelProfile;
import com.shanyangcode.common.model.dto.AiGeneration;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.langchain4j.store.memory.chat.InMemoryChatMemoryStore;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Models and memory for one authorized turn. Only the credential-free HTTP transport is pooled. */
record ChatSession(ChatModel chat, StreamingChatModel streaming, boolean serverTools,
                   String memoryId, ChatMemoryStore memory) {

    static ChatSession personal(ModelProfile profile, long userId, long sessionId, ChatMemoryStore memory) {
        var chat = OpenAiChatModel.builder()
                .httpClientBuilder(TRANSPORT)
                .baseUrl(profile.baseUrl()).apiKey(profile.apiKey()).modelName(profile.model())
                .maxRetries(0).build();
        var streaming = OpenAiStreamingChatModel.builder()
                .httpClientBuilder(TRANSPORT)
                .baseUrl(profile.baseUrl()).apiKey(profile.apiKey()).modelName(profile.model())
                .build();
        // Never replay tool calls or retrieved server documents when switching to a personal provider.
        return new ChatSession(chat, streaming, false, "ai:personal:" + userId + ":" + sessionId, memory);
    }

    /** Staged replies, tool calls and cancellations never modify persistent chat memory. */
    ChatSession staged(List<AiGeneration.Turn> history) {
        List<ChatMessage> messages = new ArrayList<>();
        if (history.size() < 10) {
            for (ChatMessage item : memory.getMessages(memoryId)) {
                if ((item instanceof UserMessage u && u.hasSingleText()) ||
                        (item instanceof AiMessage a && !a.hasToolExecutionRequests() && a.text() != null)) {
                    messages.add(item);
                }
            }
        }
        for (var turn : history) {
            messages.add(UserMessage.from(turn.question()));
            messages.add(AiMessage.from(turn.answer()));
        }
        var staged = new InMemoryChatMemoryStore();
        if (!messages.isEmpty()) {
            staged.updateMessages(memoryId, messages.subList(Math.max(0, messages.size() - 20), messages.size()));
        }
        return new ChatSession(chat, streaming, serverTools, memoryId, staged);
    }

    // LangChain4j accepts a builder per model. Keep the timeout fixed so concurrent calls
    // can share a single connection pool without caching profiles, clients or auth headers.
    private static final HttpClientBuilder TRANSPORT = new HttpClientBuilder() {
        private final Duration timeout = Duration.ofSeconds(110);
        private final HttpClient http = HttpClientBuilderLoader.loadHttpClientBuilder()
                .connectTimeout(timeout).readTimeout(timeout).build();
        @Override public Duration connectTimeout() { return timeout; }
        @Override public Duration readTimeout() { return timeout; }
        @Override public HttpClientBuilder connectTimeout(Duration ignored) { return this; }
        @Override public HttpClientBuilder readTimeout(Duration ignored) { return this; }
        @Override public HttpClient build() { return http; }
    };
}
