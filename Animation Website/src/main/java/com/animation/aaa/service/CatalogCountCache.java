package com.animation.aaa.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.IntSupplier;

/**
 * 目录总数缓存的 Redis 封装：缓存主要用于带标签翻页免回源，TTL 15 分钟。
 * 并发未命中时通过互斥锁 + 双重检查防止热点 Key（如首页无筛选总数）击穿到 MySQL；
 * Redis 不可用时不会拖垮页面：读写失败返回 null 由调用方直查 MySQL，
 * 并熔断 30 秒内不再尝试，避免每个请求都等一次连接超时。
 * 方法：
 *   get：读缓存（未命中/故障/熔断中返回 null）
 *   put：写缓存（故障或熔断中静默跳过）
 *   getOrLoad：带互斥锁的缓存读取，未命中时仅放行一个请求回源
 *   evictAll：清空全部目录总数缓存（SCAN 遍历）
 */
@Slf4j
@Component
public class CatalogCountCache {

    private static final String KEY_PREFIX = "anime:catalog:count:";
    private static final String LOCK_PREFIX = "anime:catalog:lock:";
    private static final Duration TTL = Duration.ofMinutes(15);
    /** 空结果（count == 0）短 TTL：防同一无效条件重复穿透，同时避免冷门垃圾词长期占满内存 */
    private static final Duration EMPTY_TTL = Duration.ofMinutes(2);
    private static final Duration LOCK_TTL = Duration.ofSeconds(5);
    private static final long WAIT_INTERVAL_MS = 50;
    private static final int MAX_WAIT_ROUNDS = 4;

    private final StringRedisTemplate redis;
    private final RedisCacheSupport support;

    public CatalogCountCache(StringRedisTemplate redis) {
        this.redis = redis;
        this.support = new RedisCacheSupport(redis, log, "缓存");
    }

    private static String suffix(String keyword, String tag) {
        return (tag == null ? "-" : tag) + ":" + (keyword == null ? "-" : keyword);
    }

    private static String key(String keyword, String tag) {
        return KEY_PREFIX + suffix(keyword, tag);
    }

    private static String lockKey(String keyword, String tag) {
        return LOCK_PREFIX + suffix(keyword, tag);
    }

    /** 读缓存；未命中、Redis 故障或熔断中返回 null */
    public Integer get(String keyword, String tag) {
        String v = support.get(key(keyword, tag));
        return v == null ? null : Integer.valueOf(v);
    }

    /** 写缓存；Redis 故障或熔断中静默跳过（空结果用短 TTL） */
    public void put(String keyword, String tag, int count) {
        int normalized = Math.max(0, count);
        support.put(key(keyword, tag), Integer.toString(normalized), normalized == 0 ? EMPTY_TTL : TTL);
    }

    /** 读缓存并在未命中时加互斥锁回源；Redis 故障或熔断中直查 loader */
    public int getOrLoad(String keyword, String tag, IntSupplier loader) {
        String val = support.getOrLoad(
                key(keyword, tag),
                lockKey(keyword, tag),
                v -> "0".equals(v) ? EMPTY_TTL : TTL,
                LOCK_TTL,
                WAIT_INTERVAL_MS,
                MAX_WAIT_ROUNDS,
                () -> Integer.toString(Math.max(0, loader.getAsInt())));
        return Integer.parseInt(val);
    }

    /** 目录数据变化后清空全部总数缓存（SCAN 遍历，避免 KEYS 阻塞） */
    public void evictAll() {
        if (!support.available()) {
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
            support.markUnavailable(e);
        }
    }
}
