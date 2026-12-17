package com.shanyangcode.aiservice.controller;


import com.shanyangcode.aiservice.Monitor.MonitorContext;
import com.shanyangcode.aiservice.Monitor.MonitorContextHolder;
import com.shanyangcode.aiservice.ai.AiChatService;
import com.shanyangcode.aiservice.ai.ChatSummary;
import com.shanyangcode.aiservice.model.dto.KnowledgeRequest;
import com.shanyangcode.aiservice.modelsettings.ModelAccount;
import com.shanyangcode.common.common.BaseResponse;
import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.common.ResultUtils;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.model.dto.ChatRequest;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.guardrail.InputGuardrailException;
import dev.langchain4j.model.ModelDisabledException;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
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
    private AiChatService aiChatService;

    @Resource
    private ModelAccount account;

    @Resource
    private ChatSummary chatSummary;

    @Resource
    private EmbeddingStoreIngestor embeddingStoreIngestor;

    @Value("${rag.docs-path}")
    private String docsPath;

    private final  String  TARGET_FILENAME = "PulseTalk.md";

    @PostMapping("/chat")
    public String chat(@RequestBody ChatRequest request,
                       @RequestHeader(value = "Access-Token", required = false) String token) {
        Long actor = token == null ? null : account.require(token);
        MonitorContextHolder.setContext(context(actor, request));
        try {
            return requireAnswer(aiChatService.chat(actor, request));
        } finally {
            MonitorContextHolder.clearContext();
        }
    }

    @PostMapping("/streamChat")
    public Flux<String> streamChat(@RequestBody ChatRequest request,
                                   @RequestHeader(value = "Access-Token", required = false) String token) {
        Long actor = token == null ? null : account.require(token);
        return MonitorContextHolder.monitorStream(context(actor, request), () -> aiChatService.stream(actor, request))
                // An error after the first chunk can bypass controller advice and reach the servlet logs.
                .onErrorMap(error -> error instanceof LangChain4jException
                                && !(error instanceof ModelDisabledException || error instanceof InputGuardrailException),
                        error -> new IllegalStateException("模型服务请求失败"));
    }

    private MonitorContext context(Long actor, ChatRequest request) {
        return MonitorContext.builder().userId(actor).sessionId(request.getSessionId()).build();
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

            log.info("RAG - 新增知识点成功");
            return "插入成功：已同步至 " + sourceName + " 及向量数据库";
        } catch (Exception e) {
            log.error("RAG - 向量化失败，原因 {}", e.getClass().getSimpleName());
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
        return requireAnswer(chatSummary.summarize(historyLog));
    }

    @PostMapping("/summary")
    public String chatSummaryPost(@RequestBody String historyLog) {
        return chatSummary(historyLog);
    }

    private String requireAnswer(String text) {
        if (text == null || text.isBlank()) throw new IllegalStateException("模型未返回文字");
        return text;
    }

    // The Feign callers consume String bodies, so a 200 error envelope would become an answer.
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<BaseResponse<?>> aiError(RuntimeException error) {
        if (error instanceof BusinessException e && e.getCode() == ErrorCode.NOT_LOGIN_ERROR.getCode()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ResultUtils.error(ErrorCode.NOT_LOGIN_ERROR));
        }
        if (error instanceof InputGuardrailException) {
            return ResponseEntity.badRequest().body(ResultUtils.error(ErrorCode.SENSITIVE_WORD_ERROR));
        }
        if (error instanceof IllegalArgumentException || error instanceof HttpMessageNotReadableException) {
            return ResponseEntity.badRequest().body(ResultUtils.error(ErrorCode.INVALID_PARAMETER_ERROR));
        }
        log.warn("AI 服务调用失败，原因 {}", error.getClass().getSimpleName());
        HttpStatus status = error instanceof ModelDisabledException
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
        return ResponseEntity.status(status).body(ResultUtils.error(ErrorCode.SYSTEM_ERROR, "AI 服务暂时不可用，请稍后重试。"));
    }
}
