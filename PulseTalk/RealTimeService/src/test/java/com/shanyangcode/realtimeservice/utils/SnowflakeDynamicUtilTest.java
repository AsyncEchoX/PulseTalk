package com.shanyangcode.realtimeservice.utils;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 雪花 ID 生成器测试：验证配置注入生效及 ID 唯一性
 */
class SnowflakeDynamicUtilTest {

    @Test
    void initAppliesConfiguredWorkerAndDatacenter() {
        SnowflakeDynamicUtil util = new SnowflakeDynamicUtil();
        ReflectionTestUtils.setField(util, "workerId", 3L);
        ReflectionTestUtils.setField(util, "dataCenterId", 2L);
        util.init();

        long id = SnowflakeDynamicUtil.nextId();
        // Hutool 雪花布局：sequence 12bit | workerId 5bit(shift 12) | datacenterId 5bit(shift 17)
        assertEquals(3L, (id >>> 12) & 0x1F, "workerId 必须来自配置而不是默认 0");
        assertEquals(2L, (id >>> 17) & 0x1F, "datacenterId 必须来自配置而不是默认 0");
    }

    @Test
    void generatedIdsAreUnique() {
        SnowflakeDynamicUtil util = new SnowflakeDynamicUtil();
        ReflectionTestUtils.setField(util, "workerId", 1L);
        ReflectionTestUtils.setField(util, "dataCenterId", 1L);
        util.init();

        Set<Long> ids = ConcurrentHashMap.newKeySet();
        for (int i = 0; i < 10_000; i++) {
            assertTrue(ids.add(SnowflakeDynamicUtil.nextId()), "雪花 ID 不允许重复");
        }
    }
}
