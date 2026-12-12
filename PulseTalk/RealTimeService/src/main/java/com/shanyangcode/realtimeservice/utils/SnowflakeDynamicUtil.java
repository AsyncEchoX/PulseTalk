package com.shanyangcode.realtimeservice.utils;


import cn.hutool.core.lang.Snowflake;
import cn.hutool.core.util.IdUtil;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 雪花 ID 生成工具类
 * <p>
 * workerId / datacenterId 由 Spring 注入实例字段后在 @PostConstruct 中初始化，
 * 避免 static 字段上的 @Value 不生效导致所有实例退化为 (0, 0) 产生 ID 冲突。
 */
@Slf4j
@Component
public class SnowflakeDynamicUtil {

    private static volatile Snowflake snowflake;

    @Value("${snowflake.workerId:0}")
    private long workerId;

    @Value("${snowflake.datacenterId:0}")
    private long dataCenterId;

    @PostConstruct
    public void init() {
        snowflake = IdUtil.getSnowflake(workerId, dataCenterId);
        log.info("雪花 ID 生成器初始化完成, workerId={}, datacenterId={}", workerId, dataCenterId);
    }

    /**
     * 生成雪花 ID
     *
     * @return 雪花 ID
     */
    public static long nextId() {
        Snowflake instance = snowflake;
        if (instance == null) {
            throw new IllegalStateException("SnowflakeDynamicUtil 尚未初始化");
        }
        return instance.nextId();
    }
}
