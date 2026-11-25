package com.animation.aaa.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 目录总数缓存的 Redis 封装：缓存主要用于带标签翻页免回源，TTL 15 分钟。
 * Redis 不可用时不会拖垮页面：读写失败返回 null 由调用方直查 MySQL，
 * 并熔断 30 秒内不再尝试，避免每个请求都等一次连接超时。
 * 方法：
 *   get：读缓存（未命中/故障/熔断中返回 null）
 *   put：写缓存（故障或熔断中静默跳过）
 *   evictAll：清空全部目录总数缓存（SCAN 遍历）
 */
@Slf4j
@Component
public class CatalogCountCache {

    private static final String KEY_PREFIX = "anime:catalog:count:";
    //Redis存在时间
    private static final Duration TTL = Duration.ofMinutes(15);
    // Redis 故障后的熔断时长
    private static final long UNAVAILABLE_COOLDOWN_MS = 30_000;

    private final StringRedisTemplate redis;
    //代表redis熔断结束的时刻
    private volatile long unavailableUntil = 0L;

    public CatalogCountCache(StringRedisTemplate redis) {
        this.redis = redis;
    }
    //key拼接标签和keyword
    private static String key(String keyword, String tag) {
        return KEY_PREFIX + (tag == null ? "-" : tag) + ":" + (keyword == null ? "-" : keyword);
    }

    /** 读缓存；未命中、Redis 故障或熔断中返回 null */
    public Integer get(String keyword, String tag) {
        if (!available()) {
            return null;
        }
        try {
            String v = redis.opsForValue().get(key(keyword, tag));
            return v == null ? null : Integer.valueOf(v);
        } catch (Exception e) {
            markUnavailable(e);
            return null;
        }
    }

    /** 写缓存；Redis 故障或熔断中静默跳过 */
    public void put(String keyword, String tag, int count) {
        if (!available()) {
            return;
        }
        try {
            redis.opsForValue().set(key(keyword, tag), Integer.toString(count), TTL);
        } catch (Exception e) {
            markUnavailable(e);
        }
    }

    /** 目录数据变化后清空全部总数缓存（SCAN 遍历，避免 KEYS 阻塞） */
    public void evictAll() {
        if (!available()) {
            return;
        }
        try {
            ScanOptions opts = ScanOptions.scanOptions().match(KEY_PREFIX + "*").count(200).build();
            long removed = 0;
            try (Cursor<String> cursor = redis.scan(opts)) {
                while (cursor.hasNext()) {
                    redis.delete(cursor.next());
                    removed++;
                }
            }
            if (removed > 0) {
                log.info("目录总数缓存已清空 {} 个 key", removed);
            }
        } catch (Exception e) {
            markUnavailable(e);
        }
    }
    //当前时间大于熔断结束时间即为可用
    private boolean available() {
        return System.currentTimeMillis() >= unavailableUntil;
    }

    private void markUnavailable(Exception e) {
        unavailableUntil = System.currentTimeMillis() + UNAVAILABLE_COOLDOWN_MS;
        log.warn("Redis 不可用，{} 秒内跳过缓存（详情：{}）", UNAVAILABLE_COOLDOWN_MS / 1000, e.getMessage());
    }
}
