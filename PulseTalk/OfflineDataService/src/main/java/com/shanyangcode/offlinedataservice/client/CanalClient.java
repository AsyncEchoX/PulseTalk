package com.shanyangcode.offlinedataservice.client;


import com.shanyangcode.common.utils.ImageMessageStorage;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.util.*;

import com.alibaba.fastjson2.JSON;
import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.protocol.CanalEntry;


import com.alibaba.otter.canal.protocol.Message;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.vo.MessageResponse;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "canal", name = "enabled", havingValue = "true", matchIfMissing = true)
@Slf4j
@SuppressWarnings("BusyWait")
public class CanalClient implements CommandLineRunner {

    private final CanalConnector canalConnector;
    private final StringRedisTemplate stringRedisTemplate;

    @Value("${canal.filter:.*\\..*}")
    private String canalFilter = ".*\\..*";

    private volatile boolean running = true;
    private volatile boolean needReconnect = false;
    private volatile Thread workerThread;

    @Autowired
    public CanalClient(CanalConnector canalConnector, StringRedisTemplate stringRedisTemplate) {
        this.canalConnector = canalConnector;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    private static final int MAX_RETRY_TIMES = 5; // 发生错误后最大重试次数

    private static final long INITIAL_RETRY_DELAY = 1000; // 初始重试延迟1秒

    private static final long MAX_RETRY_DELAY = 60000; // 最大重试延迟60秒

    private static final long HEARTBEAT_INTERVAL = 30000; // 30秒发送一次心跳

    private static final long IDLE_CHECK_INTERVAL = 5000; // 5秒检查一次空闲状态
    // 需要监听的表名集合
    static final Set<String> MONITOR_TABLES = Set.of("pulsetalk.message");

    @Override
    public void run(String... args) {
        Thread thread = new Thread(this::process, "canal-client-worker");
        thread.setDaemon(true);
        this.workerThread = thread;
        thread.start();
    }

    @PreDestroy
    public void stop() {
        running = false;
        Thread thread = workerThread;
        if (thread != null) {
            thread.interrupt();
        }
        try {
            if (canalConnector != null) {
                canalConnector.disconnect();
            }
        } catch (Exception e) {
            log.warn("关闭 Canal 连接时出现异常: {}", e.getMessage());
        }
    }

    boolean isNeedReconnect() {
        return needReconnect;
    }

    static boolean isMonitoredTable(String schemaName, String tableName) {
        if (schemaName == null || tableName == null) {
            return false;
        }
        String fullTableName = (schemaName + "." + tableName).toLowerCase(Locale.ROOT);
        return MONITOR_TABLES.contains(fullTableName);
    }


    private void process() {
        log.info("====== Canal 消费线程已启动 ======");

        int batchSize = 1000;
        int retryTimes = 0;
        long retryDelay = INITIAL_RETRY_DELAY;
        long lastActiveTime = System.currentTimeMillis();

        try {
            while (running) {
                try {
                    // 检查连接状态（SimpleCanalConnector.checkValid() 固定返回 true，必须配合 needReconnect 标志）
                    if (needReconnect || !canalConnector.checkValid()) {
                        reconnectCanal();
                        needReconnect = false;
                        retryTimes = 0;
                        retryDelay = INITIAL_RETRY_DELAY;
                        lastActiveTime = System.currentTimeMillis();
                    }

                    // 检查是否需要发送心跳
                    long currentTime = System.currentTimeMillis();
                    if (currentTime - lastActiveTime > HEARTBEAT_INTERVAL) {
                        sendHeartbeat();
                        lastActiveTime = currentTime;
                        continue;
                    }

                    Message message = canalConnector.getWithoutAck(batchSize);
                    long batchId = message.getId();
                    int size = message.getEntries().size();

                    if (batchId == -1 || size == 0) {
                        // 没有数据时短暂休眠，避免CPU空转
                        Thread.sleep(IDLE_CHECK_INTERVAL);
                        continue;
                    }

                    lastActiveTime = System.currentTimeMillis(); // 更新最后活跃时间

                    try {
                        handleMessage(message.getEntries());
                        canalConnector.ack(batchId);
                        retryTimes = 0;
                        retryDelay = INITIAL_RETRY_DELAY;
                    } catch (Exception e) {
                        log.error("处理消息内容出错，尝试回滚", e);
                        safeRollback(batchId);
                        throw e;
                    }

                } catch (InterruptedException e) {
                    if (!running) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                } catch (Exception e) {
                    needReconnect = true;
                    log.error("处理canal消息出错", e);

                    if (retryTimes++ >= MAX_RETRY_TIMES) {
                        log.error("达到最大重试次数{}，等待后重新尝试", MAX_RETRY_TIMES);
                        retryTimes = 0;
                        try {
                            Thread.sleep(MAX_RETRY_DELAY);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                        continue;
                    }

                    long sleepTime = Math.min(retryDelay * 2, MAX_RETRY_DELAY);
                    log.warn("{}秒后尝试第{}次重连...", sleepTime / 1000, retryTimes);
                    try {
                        Thread.sleep(sleepTime);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    retryDelay = sleepTime;
                }
            }
        } finally {
            try {
                canalConnector.disconnect();
            } catch (Exception ignored) {
            }
            log.info("====== Canal 消费线程已停止 ======");
        }
    }


    /**
     * 发送心跳保持连接
     */
    private void sendHeartbeat() {
        try {
            // 发送空ack作为心跳
            canalConnector.ack(-1);
            log.debug("发送心跳保持连接");
        } catch (Exception e) {
            log.error("发送心跳失败", e);
            needReconnect = true;
            try {
                canalConnector.disconnect();
            } catch (Exception ex) {
                log.error("断开连接出错", ex);
            }
        }
    }

    private void reconnectCanal() {
        try {
            try {
                canalConnector.disconnect();
            } catch (Exception ex) {
                log.debug("重连前断开旧 Canal 连接忽略异常: {}", ex.getMessage());
            }
            canalConnector.connect();
            canalConnector.subscribe(canalFilter);
            canalConnector.rollback();
            log.info("成功重新连接到Canal服务器");
        } catch (Exception e) {
            log.error("连接Canal服务器失败", e);
            throw e;
        }
    }

    private void safeRollback(long batchId) {
        try {
            canalConnector.rollback(batchId);
        } catch (Exception ex) {
            log.error("回滚canal消息出错", ex);
            needReconnect = true;
            try {
                canalConnector.disconnect();
            } catch (Exception e) {
                log.error("断开连接出错", e);
            }
        }
    }


    private void handleMessage(List<CanalEntry.Entry> entries) {
        for (CanalEntry.Entry entry : entries) {
            if (entry.getEntryType() == CanalEntry.EntryType.TRANSACTIONBEGIN || entry.getEntryType() == CanalEntry.EntryType.TRANSACTIONEND) {
                continue;
            }

            CanalEntry.RowChange rowChange;
            try {
                rowChange = CanalEntry.RowChange.parseFrom(entry.getStoreValue());
            } catch (Exception e) {
                throw new RuntimeException("解析binlog事件错误", e);
            }

            String schemaName = entry.getHeader().getSchemaName();
            String tableName = entry.getHeader().getTableName();

            if (!isMonitoredTable(schemaName, tableName)) {
                continue;
            }

            CanalEntry.EventType eventType = rowChange.getEventType();

            log.info("======> binlog[{}:{}], name[{},{}], eventType: {}", entry.getHeader().getLogfileName(), entry.getHeader().getLogfileOffset(), schemaName, tableName, eventType);


            for (CanalEntry.RowData rowData : rowChange.getRowDatasList()) {
                if (rowChange.getEventType() == CanalEntry.EventType.INSERT) {
                    handleInsert(rowData.getAfterColumnsList(), tableName);
                } else if (eventType == CanalEntry.EventType.UPDATE || eventType == CanalEntry.EventType.DELETE) {
                    var columns = eventType == CanalEntry.EventType.DELETE ?
                            rowData.getBeforeColumnsList() : rowData.getAfterColumnsList();
                    for (var column : columns) {
                        if ("session_id".equals(column.getName())) {
                            stringRedisTemplate.delete(CommonConstant.SESSION_KEY_REDIS + column.getValue());
                        }
                    }
                }
            }
        }
    }


    // 在你的 Canal 处理方法中
    private void handleInsert(List<CanalEntry.Column> columns, String tableName) {
        Map<String, String> map = new HashMap<>();
        for (CanalEntry.Column column : columns) {
            map.put(column.getName(), column.getValue());
        }
        log.debug("同步消息表 {}", tableName);

        // 1. 构建完整的消息对象
        MessageResponse messageResponse = buildMessageFromMap(map);
        messageResponse.setClientMessageId(map.get("client_message_id"));
        storeMessageToRedis(messageResponse);

    }



    private static final ThreadLocal<SimpleDateFormat> DATE_FORMATTER = ThreadLocal.withInitial(() -> {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        sdf.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return sdf;
    });


    void storeMessageToRedis(MessageResponse messageResponse) {
        String key = CommonConstant.SESSION_KEY_REDIS + messageResponse.getSessionId();
        String messageJson = JSON.toJSONString(messageResponse);

        try {
            double score = DATE_FORMATTER.get().parse(messageResponse.getCreatedTime()).getTime();
            long cutoff = System.currentTimeMillis() - CommonConstant.SEVEN_DAYS_MILLIS;

            stringRedisTemplate.executePipelined(new SessionCallback<>() {
                @Override
                @SuppressWarnings("NullableProblems")
                public <K, V> Object execute(RedisOperations<K, V> operations) throws DataAccessException {
                    StringRedisTemplate template = (StringRedisTemplate) operations;
                    // 写入消息
                    template.opsForZSet().add(key, messageJson, score);
                    // 清理 7 天前的数据并设置过期时间，避免不活跃会话长期占用 Redis 内存
                    template.opsForZSet().removeRangeByScore(key, 0, cutoff);
                    template.expire(key, Duration.ofDays(8));
                    return null;
                }
            });
            log.debug("消息已存入Redis, sessionId={}, messageId={}",
                    messageResponse.getSessionId(), messageResponse.getMessageId());

        } catch (Exception e) {
            log.error("存储消息到Redis失败, sessionId={}, messageId={}",
                    messageResponse.getSessionId(), messageResponse.getMessageId(), e);
            // 必须向上抛出：吞掉异常会导致外层正常 ack、位点推进，这条消息的热数据永久丢失。
            // 抛出后由 process 统一 rollback 并按退避策略重试。
            throw new RuntimeException("存储消息到Redis失败, messageId=" + messageResponse.getMessageId(), e);
        }
    }

    MessageResponse buildMessageFromMap(Map<String, String> map) {
        MessageResponse messageResponse = new MessageResponse();
        messageResponse.setSessionId(Long.valueOf(map.get("session_id")));
        messageResponse.setSenderId(Long.valueOf(map.get("sender_id")));
        messageResponse.setMessageId(Long.valueOf(map.get("message_id")));
        Integer type = Integer.valueOf(map.get("type"));
        messageResponse.setType(type);
        messageResponse.setSessionType(Integer.valueOf(map.get("session_type")));
        messageResponse.setCreatedTime(map.get("created_time"));

        // 根据消息类型解析 content（包含图片提问与红包 JSON）
        MessageBody body = ImageMessageStorage.decodeMessageBody(type, map.get("content"));
        if (StringUtils.isEmpty(map.get("reply_id"))) {
            body.setReplyId(null);
        } else {
            body.setReplyId(Long.valueOf(map.get("reply_id")));
        }
        messageResponse.setBody(body);
        return messageResponse;
    }
}
