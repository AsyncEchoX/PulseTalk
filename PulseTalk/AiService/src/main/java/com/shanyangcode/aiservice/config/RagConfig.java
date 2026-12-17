package com.shanyangcode.aiservice.config;

import dev.langchain4j.data.document.splitter.DocumentByParagraphSplitter;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.DisabledEmbeddingModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.sql.SQLException;
import java.util.List;

@Configuration
@Slf4j
public class RagConfig {
    @Bean
    public EmbeddingStoreIngestor embeddingStoreIngestor(EmbeddingModel model, EmbeddingStore<TextSegment> store) {
        return EmbeddingStoreIngestor.builder()
                .documentSplitter(new DocumentByParagraphSplitter(300, 100))
                .textSegmentTransformer(textSegment -> TextSegment.from(
                        textSegment.metadata().getString("file_name") + "\n" + textSegment.text(),
                        textSegment.metadata()))
                .embeddingModel(model)
                .embeddingStore(store)
                .build();
    }

    @Bean
    public ContentRetriever contentRetriever(EmbeddingModel model, EmbeddingStore<TextSegment> store,
                                             EmbeddingStoreConfig config) {
        if (model instanceof DisabledEmbeddingModel) return query -> List.of();
        var retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingStore(store)
                .embeddingModel(model)
                .maxResults(5)
                .minScore(0.75)
                .build();
        return optionalRetriever(config, retriever);
    }

    static ContentRetriever optionalRetriever(EmbeddingStoreConfig config, ContentRetriever retriever) {
        // 同一进程首次发现文档后直接检索。空库在下次提问时重新检查，以便识别新导入的文档。
        return new ContentRetriever() {
            private volatile boolean populated;

            @Override
            public List<Content> retrieve(Query query) {
                try {
                    if (!populated) populated = config.hasDocuments();
                    return populated ? retriever.retrieve(query) : List.of();
                } catch (SQLException | RuntimeException e) {
                    // 向量模型权限与对话权限可能不同，普通对话仍然可用。
                    log.warn("知识库检索失败，本轮跳过补充资料，原因 {}", e.getClass().getSimpleName());
                    return List.of();
                }
            }
        };
    }
}
