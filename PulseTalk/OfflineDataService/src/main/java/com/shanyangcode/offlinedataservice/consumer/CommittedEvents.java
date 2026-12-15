package com.shanyangcode.offlinedataservice.consumer;

import com.alibaba.fastjson2.JSON;
import com.shanyangcode.common.constant.CommonConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** No message text in the outbox. Replays resolve the latest view, including recalls. */
@Component
@RequiredArgsConstructor
@Slf4j
public class CommittedEvents {
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String,String> kafka;

    private record Event(long sessionId,long seq,long messageId,String kind) {}

    @Scheduled(fixedDelayString="${messaging.publish-delay-ms:75}")
    public void publish() {
        var events = jdbc.query("""
                SELECT e.session_id,e.seq,e.message_id,e.kind FROM message_event e
                WHERE e.published_at IS NULL AND e.next_retry_at<=NOW(3)
                  AND NOT EXISTS(SELECT 1 FROM message_event p WHERE p.session_id=e.session_id
                     AND p.seq<e.seq AND p.published_at IS NULL AND p.next_retry_at>NOW(3))
                ORDER BY e.created_at,e.session_id,e.seq LIMIT 100
                """,(r,i)->new Event(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4)));
        var paused = new HashSet<Long>();
        var published = new ArrayList<Long>();
        for (var event : events) {
            if (paused.contains(event.sessionId)) continue;
            try {
                kafka.send(CommonConstant.KAFKA_MESSAGE_TOPIC_PUSH, String.valueOf(event.sessionId),
                        JSON.toJSONString(Map.of("event",event.kind,"seq",event.seq,"sessionId",event.sessionId,
                                "messageId",event.messageId))).get(5,TimeUnit.SECONDS);
                published.add(event.sessionId);
                published.add(event.seq);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                paused.add(event.sessionId);
                jdbc.update("""
                    UPDATE message_event SET next_retry_at=TIMESTAMPADD(SECOND,LEAST(60,POW(2,attempts)),NOW(3)),
                    attempts=attempts+1 WHERE session_id=? AND seq=?
                    """,event.sessionId,event.seq);
                log.warn("延迟重试推送 session={}, seq={}",event.sessionId,event.seq);
            }
        }
        // One commit for all confirmed events. A crash before marking causes safe redelivery.
        if (!published.isEmpty()) {
            String slots = String.join(",", Collections.nCopies(published.size()/2, "(?,?)"));
            jdbc.update("UPDATE message_event SET published_at=NOW(3) " +
                    "WHERE published_at IS NULL AND (session_id, seq) IN (" + slots + ")", published.toArray());
        }
    }

    @Scheduled(fixedDelay=3600000,initialDelay=60000)
    public void prune() {
        jdbc.update("DELETE FROM message_event WHERE published_at IS NOT NULL AND created_at<NOW()-INTERVAL 30 DAY LIMIT 5000");
    }
}
