package com.shanyangcode.redpacketservice.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 红包金额分配算法的功能、边界与异常场景测试
 */
class RedPacketAlgorithmTest {

    // ==================== 普通红包 ====================

    @Test
    void normalExactDivision() {
        List<Long> amounts = RedPacketAlgorithm.allocateNormalRedPacket(100, 4);
        assertEquals(4, amounts.size());
        assertEquals(List.of(25L, 25L, 25L, 25L), amounts);
    }

    @Test
    void normalWithRemainder() {
        List<Long> amounts = RedPacketAlgorithm.allocateNormalRedPacket(100, 3);
        assertEquals(3, amounts.size());
        assertEquals(100L, amounts.stream().mapToLong(Long::longValue).sum());
        long max = amounts.stream().mapToLong(Long::longValue).max().orElseThrow();
        long min = amounts.stream().mapToLong(Long::longValue).min().orElseThrow();
        assertTrue(max - min <= 1, "均分红包任意两份差额不应超过1分");
    }

    @Test
    void normalMinimumBoundary() {
        // 总金额恰好等于个数：每份只能是最小的1分
        List<Long> amounts = RedPacketAlgorithm.allocateNormalRedPacket(3, 3);
        assertEquals(List.of(1L, 1L, 1L), amounts);
    }

    @Test
    void normalSinglePacket() {
        assertEquals(List.of(7L), RedPacketAlgorithm.allocateNormalRedPacket(7, 1));
    }

    @Test
    void normalInsufficientAmount() {
        // 总金额不足以让每个红包分到1分
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateNormalRedPacket(2, 3));
    }

    @Test
    void normalInvalidParams() {
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateNormalRedPacket(0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateNormalRedPacket(-1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateNormalRedPacket(100, 0));
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateNormalRedPacket(100, -2));
    }

    // ==================== 拼手气红包 ====================

    @Test
    void randomSinglePacketGetsAll() {
        assertEquals(List.of(100L), RedPacketAlgorithm.allocateRandomRedPacket(100, 1));
    }

    @Test
    void randomMinimumBoundary() {
        // 总金额等于个数，每份1分
        List<Long> amounts = RedPacketAlgorithm.allocateRandomRedPacket(5, 5);
        assertEquals(5, amounts.size());
        assertEquals(5L, amounts.stream().mapToLong(Long::longValue).sum());
        amounts.forEach(amount -> assertTrue(amount >= 1));
    }

    @Test
    void randomFallbackToNormalWhenRemainTooSmall() {
        // remainAmount(3) < totalCount(5)，退化为均分，总额与最小值约束仍须满足
        List<Long> amounts = RedPacketAlgorithm.allocateRandomRedPacket(8, 5);
        assertEquals(5, amounts.size());
        assertEquals(8L, amounts.stream().mapToLong(Long::longValue).sum());
        amounts.forEach(amount -> assertTrue(amount >= 1));
    }

    @Test
    void randomRemainEqualsCount() {
        // remainAmount == totalCount 的切割点耗尽边界，不应死循环且总额正确
        List<Long> amounts = RedPacketAlgorithm.allocateRandomRedPacket(10, 5);
        assertEquals(5, amounts.size());
        assertEquals(10L, amounts.stream().mapToLong(Long::longValue).sum());
        amounts.forEach(amount -> assertTrue(amount >= 1));
    }

    @RepeatedTest(20)
    void randomInvariantsAlwaysHold() {
        long totalAmount = 1000;
        int totalCount = 7;
        List<Long> amounts = RedPacketAlgorithm.allocateRandomRedPacket(totalAmount, totalCount);
        assertEquals(totalCount, amounts.size());
        assertEquals(totalAmount, amounts.stream().mapToLong(Long::longValue).sum(),
                "拼手气红包各份之和必须等于总金额");
        amounts.forEach(amount -> assertTrue(amount >= 1, "每份至少1分"));
    }

    @Test
    void randomInvalidParams() {
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateRandomRedPacket(0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateRandomRedPacket(100, 0));
        assertThrows(IllegalArgumentException.class,
                () -> RedPacketAlgorithm.allocateRandomRedPacket(2, 3));
    }

    @Test
    void normalLargeAmountDistribution() {
        // 大额 + 大数量边界：总额守恒、无重复之外的异常、每份>=1
        List<Long> amounts = RedPacketAlgorithm.allocateNormalRedPacket(20_000_00, 500);
        assertEquals(500, amounts.size());
        assertEquals(20_000_00L, amounts.stream().mapToLong(Long::longValue).sum());
        amounts.forEach(amount -> assertTrue(amount >= 1));
        Set<Long> distinct = new HashSet<>(amounts);
        assertTrue(distinct.size() <= 2, "均分最多只有两种金额");
    }
}
