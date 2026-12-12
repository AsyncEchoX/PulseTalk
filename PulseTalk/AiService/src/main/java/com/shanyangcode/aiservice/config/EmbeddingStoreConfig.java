package com.shanyangcode.aiservice.config;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.pgvector.PgVectorEmbeddingStore;
import lombok.RequiredArgsConstructor;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
public class EmbeddingStoreConfig {

    @Value("${pgvector.host}")
    private String host;

    @Value("${pgvector.port}")
    private int port;

    @Value("${pgvector.database}")
    private String database;

    @Value("${pgvector.user}")
    private String user;

    @Value("${pgvector.password}")
    private String password;

    @Value("${pgvector.table}")
    private String table;

    public boolean hasDocuments() throws SQLException {
        if (!table.matches("[a-zA-Z_][a-zA-Z0-9_]*")) throw new IllegalArgumentException("无效的向量表名");
        try (var db = DriverManager.getConnection("jdbc:postgresql://" + host + ":" + port + "/" + database, user, password);
             var query = db.createStatement();
             var rows = query.executeQuery("SELECT 1 FROM " + table + " LIMIT 1")) {
            return rows.next();
        }
    }

    @Bean
    public EmbeddingStore<TextSegment> initEmbeddingStore() {

        return PgVectorEmbeddingStore.builder()
                .table(table)
                .dropTableFirst(false)
                .createTable(true)
                .host(host)
                .port(port)
                .user(user)
                .password(password)
                .dimension(1024)
                .database(database)
                .build();
    }
}
