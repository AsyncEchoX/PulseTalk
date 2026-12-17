package com.shanyangcode.aiservice.config;

import dev.langchain4j.model.embedding.DisabledEmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class RagConfigTest {
    private final EmbeddingStoreConfig config = mock(EmbeddingStoreConfig.class);
    private final ContentRetriever model = mock(ContentRetriever.class);
    private final Query query = Query.from("test");

    @Test
    void noKeyDoesNotRequireAnEmbeddingRequest() {
        var retriever = new RagConfig().contentRetriever(new DisabledEmbeddingModel(), null, config);
        assertTrue(retriever.retrieve(query).isEmpty());
        verifyNoInteractions(config);
    }

    @Test
    void emptyStoreDoesNotChargeForEmbeddingsAndNewDocumentsAreDiscovered() throws Exception {
        when(config.hasDocuments()).thenReturn(false, true);
        var retriever = RagConfig.optionalRetriever(config, model);
        assertTrue(retriever.retrieve(query).isEmpty());
        verifyNoInteractions(model);
        var documents = List.of(Content.from("new"));
        when(model.retrieve(query)).thenReturn(documents);
        assertEquals(documents, retriever.retrieve(query));
        assertEquals(documents, retriever.retrieve(query));
        verify(config, times(2)).hasDocuments();
    }

    @Test
    void optionalSearchCanFailAndRecoverWithoutBlockingChat() throws Exception {
        when(config.hasDocuments()).thenThrow(new SQLException("test")).thenReturn(true);
        var documents = List.of(Content.from("answer"));
        when(model.retrieve(query)).thenThrow(new IllegalStateException("test")).thenReturn(documents);
        var retriever = RagConfig.optionalRetriever(config, model);
        assertTrue(retriever.retrieve(query).isEmpty());
        assertTrue(retriever.retrieve(query).isEmpty());
        assertEquals(documents, retriever.retrieve(query));
    }
}
