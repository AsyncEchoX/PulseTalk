package com.shanyangcode.aiservice.ai;

import com.shanyangcode.aiservice.modelsettings.ModelSettingsService;
import com.shanyangcode.aiservice.tool.EmailTool;
import com.shanyangcode.aiservice.tool.RagTool;
import com.shanyangcode.aiservice.tool.TimeTool;
import com.shanyangcode.common.model.dto.AiGeneration;
import com.shanyangcode.common.model.dto.ChatRequest;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.langchain4j.store.memory.chat.InMemoryChatMemoryStore;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Flux;

import java.util.List;

@Configuration
public class AiChatService {

    @Resource
    private ChatModel chatModel;

    @Autowired(required = false)
    private McpToolProvider mcpToolProvider;

    @Resource
    private ChatMemoryStore redisChatMemoryStore;

    @Resource
    private ModelSettingsService settings;

    @Resource
    private VisionChat vision;

    @Resource
    private ContentRetriever contentRetriever;

    @Resource
    private RagTool ragTool;

    @Resource
    private EmailTool emailTool;

    @Resource
    private StreamingChatModel streamingChatModel;

    @Bean
    public ChatSummary chatSummary(ChatModel model) {
        // Summaries must never use the shared "default" chat memory or invoke chat tools.
        return AiServices.builder(ChatSummary.class).chatModel(model).build();
    }

    public String chat(Long actor, ChatRequest request) {
        var session = resolve(actor, request.getSessionId());
        return request.getImage() == null
                ? withMemory(session).chat(session.memoryId(), request.getPrompt())
                : vision.chat(request, session);
    }

    public Flux<String> stream(Long actor, ChatRequest request) {
        return stream(resolve(actor, request.getSessionId()), request);
    }

    public Flux<String> generate(long actor, ChatRequest request, List<AiGeneration.Turn> history) {
        return stream(resolve(actor, request.getSessionId()).staged(history), request);
    }

    private Flux<String> stream(ChatSession session, ChatRequest request) {
        return request.getImage() == null
                ? withMemory(session).streamChat(session.memoryId(), request.getPrompt())
                : vision.stream(request, session);
    }

    private ChatSession resolve(Long actor, Long sessionId) {
        if (sessionId == null) throw new IllegalArgumentException("缺少会话编号");
        if (actor == null) {
            // Legacy tokenless Feign calls cannot select an account or access persistent memory.
            return new ChatSession(chatModel, streamingChatModel, false, "temporary", new InMemoryChatMemoryStore());
        }
        return settings.find(actor)
                .map(profile -> ChatSession.personal(profile, actor, sessionId, redisChatMemoryStore))
                .orElseGet(() -> new ChatSession(chatModel, streamingChatModel, true,
                        "ai:server:" + actor + ":" + sessionId, redisChatMemoryStore));
    }

    private AiChat withMemory(ChatSession session) {
        var builder = AiServices.builder(AiChat.class)
                .chatModel(session.chat())
                .streamingChatModel(session.streaming())
                .chatMemoryProvider(memoryId -> MessageWindowChatMemory.builder()
                        .id(memoryId)
                        .chatMemoryStore(session.memory())
                        .maxMessages(20)
                        .build());
        if (session.serverTools()) {
            builder.contentRetriever(contentRetriever).tools(new TimeTool(), ragTool, emailTool);
            if (mcpToolProvider != null) builder.toolProvider(mcpToolProvider);
        }
        return builder.build();
    }
}
