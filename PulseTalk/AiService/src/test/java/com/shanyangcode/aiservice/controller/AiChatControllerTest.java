package com.shanyangcode.aiservice.controller;

import com.shanyangcode.aiservice.model.dto.KnowledgeRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class AiChatControllerTest {

    @Test
    void blocksPathTraversalAndBlankInput(@TempDir Path tempDir) {
        AiChatController controller = new AiChatController();
        ReflectionTestUtils.setField(controller, "docsPath", tempDir.toString());

        KnowledgeRequest traversal = new KnowledgeRequest();
        traversal.setQuestion("Q");
        traversal.setAnswer("A");
        traversal.setSourceName("../escape.md");

        String res = controller.insertKnowledge(traversal);
        assertTrue(res.contains("非法"));
        assertFalse(Files.exists(tempDir.getParent().resolve("escape.md")));

        KnowledgeRequest blank = new KnowledgeRequest();
        blank.setQuestion(" ");
        blank.setAnswer("A");
        assertTrue(controller.insertKnowledge(blank).contains("不能为空"));
    }
}
