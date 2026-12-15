package com.shanyangcode.offlinedataservice.service;

import com.shanyangcode.common.utils.MessageRows;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@RequiredArgsConstructor
public class SearchBackfill implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    @Override
    public void run(ApplicationArguments args) {
        long after = Long.MIN_VALUE;
        while (true) {
            var ids = jdbc.queryForList("""
                    SELECT m.message_id FROM message m LEFT JOIN message_search x ON x.message_id=m.message_id
                    WHERE m.message_id>? AND x.message_id IS NULL AND m.recalled_at IS NULL
                    ORDER BY m.message_id LIMIT 500
                    """,Long.class,after);
            if (ids.isEmpty()) return;
            tx.executeWithoutResult(status -> {
                String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
                var rows = jdbc.query("""
                        SELECT message_id,session_id,created_time,type,content FROM message
                        WHERE message_id IN (%s) AND recalled_at IS NULL ORDER BY message_id FOR SHARE
                        """.formatted(placeholders), (r,i)->new Object[]{r.getLong(1),r.getLong(2),r.getTimestamp(3),r.getInt(4),
                                MessageRows.searchable(r.getInt(4),r.getString(5))},ids.toArray());
                jdbc.batchUpdate("""
                        INSERT INTO message_search(message_id,session_id,created_time,type,search_text)
                        VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE search_text=VALUES(search_text)
                        """,rows);
            });
            after = ids.get(ids.size()-1);
        }
    }
}
