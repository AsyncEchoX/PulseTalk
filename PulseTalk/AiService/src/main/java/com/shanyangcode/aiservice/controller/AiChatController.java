package com.shanyangcode.aiservice.controller;


import com.shanyangcode.aiservice.Monitor.MonitorContext;
import com.shanyangcode.aiservice.Monitor.MonitorContextHolder;
import com.shanyangcode.aiservice.ai.AiChat;
import com.shanyangcode.aiservice.ai.VisionChat;
import com.shanyangcode.aiservice.model.dto.KnowledgeRequest;
import com.shanyangcode.common.model.dto.ChatRequest;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

@RequestMapping("/api/ai")
@Slf4j
@RestController
public class AiChatController {

    @Resource
    private AiChat aiChat;

    @Resource
    private VisionChat visionChat;


    @Resource
    private EmbeddingStoreIngestor embeddingStoreIngestor;

    @Value("${rag.docs-path}")
    private String docsPath;

    private final  String  TARGET_FILENAME = "PulseTalk.md";

    @PostMapping("/chat")
    public String chat(@RequestBody ChatRequest request) {
        MonitorContextHolder.setContext(context(request));
        try {
            return request.getImage() == null
                    ? aiChat.chat(request.getSessionId(), request.getPrompt())
                    : visionChat.chat(request);
        } catch (IllegalArgumentException e) {
            if (request.getImage() == null) throw e;
            return "无法解析图片，请检查图片格式、大小与提问内容。";
        } catch (RuntimeException e) {
            if (request.getImage() == null) throw e;
            log.warn("图片分析失败，原因 {}", e.getClass().getSimpleName());
            return "图片分析暂时不可用，请稍后重新发送。";
        } finally {
            MonitorContextHolder.clearContext();
        }
    }

    @PostMapping("/streamChat")
    public Flux<String> streamChat(@RequestBody ChatRequest request) {
        return Flux.defer(() -> {
            MonitorContextHolder.setContext(context(request));
            try {
                Flux<String> stream = request.getImage() == null
                        ? aiChat.streamChat(request.getSessionId(), request.getPrompt())
                        : visionChat.stream(request);
                return stream.doFinally(signal -> MonitorContextHolder.clearContext());
            } catch (RuntimeException e) {
                MonitorContextHolder.clearContext();
                throw e;
            }
        });
    }

    private MonitorContext context(ChatRequest request) {
        return MonitorContext.builder().userId(request.getUserId()).sessionId(request.getSessionId()).build();
    }

    @PostMapping("/insert")
    public String insertKnowledge(@RequestBody KnowledgeRequest knowledgeRequest) {
        if (knowledgeRequest == null
                || knowledgeRequest.getQuestion() == null || knowledgeRequest.getQuestion().isBlank()
                || knowledgeRequest.getAnswer() == null || knowledgeRequest.getAnswer().isBlank()) {
            return "插入失败：问题和答案不能为空";
        }
        String sourceName = (knowledgeRequest.getSourceName() != null && !knowledgeRequest.getSourceName().isBlank())
                ? knowledgeRequest.getSourceName().trim()
                : TARGET_FILENAME;
        if (sourceName.contains("/") || sourceName.contains("\\")
                || sourceName.contains("..") || sourceName.indexOf('\0') >= 0) {
            return "插入失败：非法的来源文件名";
        }

        // 1. 格式化内容
        String formattedContent = String.format("### Q：%s\n\nA：%s", knowledgeRequest.getQuestion(), knowledgeRequest.getAnswer());

        // 2. 写入物理文件 (PulseTalk.md)
        boolean writeSuccess = appendToFile(formattedContent, sourceName);
        if (!writeSuccess) {
            return "插入失败：无法写入本地文件";
        }

        // 3. 存入向量数据库 (RAG)
        try {
            // 设置来源元数据
            Metadata metadata = Metadata.from("file_name", sourceName);

            // 创建文档并 Embedding
            Document document = Document.from(formattedContent, metadata);
            embeddingStoreIngestor.ingest(document);

            log.info("RAG - 新增知识点成功: {}", knowledgeRequest.getQuestion());
            return "插入成功：已同步至 " + sourceName + " 及向量数据库";
        } catch (Exception e) {
            log.error("RAG - 向量化失败", e);
            return "插入部分成功：文件已写入，但向量库更新失败";
        }
    }



    private synchronized boolean appendToFile(String content, String sourceName) {
        try {
            Path baseDir = Paths.get(docsPath).toAbsolutePath().normalize();
            Path filePath = baseDir.resolve(sourceName).normalize();
            if (!filePath.startsWith(baseDir) || !filePath.getParent().equals(baseDir)) {
                log.warn("RAG - 拒绝写入越界路径: {}", sourceName);
                return false;
            }
            log.info("文件实际写入位置: {}", filePath);
            // 如果文件不存在，先创建
            if (!Files.exists(filePath)) {
                Files.createDirectories(filePath.getParent());
                Files.createFile(filePath);
            }

            // 准备要写入的文本，前后加换行符确保格式独立
            String textToAppend = "\n\n" + content;

            // 执行追加写入
            Files.writeString(
                    filePath,
                    textToAppend,
                    StandardOpenOption.APPEND,
                    StandardOpenOption.CREATE
            );
            return true;
        } catch (IOException e) {
            log.error("RAG - 写入本地文件失败: {}", e.getMessage(), e);
            return false;
        }
    }


    @GetMapping("/summary")
    public String chatSummary(@RequestParam String historyLog) {
        return aiChat.chatSummary(historyLog);
    }

    @PostMapping("/summary")
    public String chatSummaryPost(@RequestBody String historyLog) {
        return aiChat.chatSummary(historyLog);
    }
}
