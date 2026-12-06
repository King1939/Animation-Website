package com.animation.aaa.service;

import org.slf4j.Logger;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Redis 缓存公共支撑：封装 30 秒故障熔断与基于 SET NX PX + Lua 校验释放的互斥回源锁。
 */
final class RedisCacheSupport {

    private static final long UNAVAILABLE_COOLDOWN_MS = 30_000;
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final Logger log;
    private final String sceneName;
    private volatile long unavailableUntil = 0L;

    RedisCacheSupport(StringRedisTemplate redis, Logger log, String sceneName) {
        this.redis = redis;
        this.log = log;
        this.sceneName = sceneName;
    }

    String get(String key) {
        if (!available()) {
            return null;
        }
        try {
            return redis.opsForValue().get(key);
        } catch (Exception e) {
            markUnavailable(e);
            return null;
        }
    }

    void put(String key, String value, Duration ttl) {
        if (!available() || value == null || value.isBlank()) {
            return;
        }
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (Exception e) {
            markUnavailable(e);
        }
    }

    /**
     * 带互斥锁与双重检查的缓存回源：防止热点 Key 过期瞬间大量并发穿透到下游。
     */
    String getOrLoad(String cacheKey, String lockKey, Duration ttl, Duration lockTtl,
                     long waitIntervalMs, int maxWaitRounds, Supplier<String> loader) {
        return getOrLoad(cacheKey, lockKey, v -> ttl, lockTtl, waitIntervalMs, maxWaitRounds, loader);
    }

    /**
     * 支持按返回值动态选择 TTL（如正常数据长 TTL、空值/失败占位短 TTL）。
     */
    String getOrLoad(String cacheKey, String lockKey, Function<String, Duration> ttlSelector,
                     Duration lockTtl, long waitIntervalMs, int maxWaitRounds, Supplier<String> loader) {
        String cached = get(cacheKey);
        if (cached != null) {
            return cached;
        }
        if (!available()) {
            return loader.get();
        }
        String token = tryLock(lockKey, lockTtl);
        if (token != null) {
            try {
                String again = get(cacheKey);
                if (again != null) {
                    return again;
                }
                String loaded = loader.get();
                if (loaded != null && !loaded.isBlank()) {
                    Duration ttl = ttlSelector.apply(loaded);
                    if (ttl != null && !ttl.isNegative() && !ttl.isZero()) {
                        put(cacheKey, loaded, ttl);
                    }
                }
                return loaded;
            } finally {
                unlock(lockKey, token);
            }
        }
        if (!available()) {
            return loader.get();
        }
        for (int i = 0; i < maxWaitRounds && available(); i++) {
            sleepQuietly(waitIntervalMs);
            String val = get(cacheKey);
            if (val != null) {
                return val;
            }
            if (!isLocked(lockKey)) {
                break;
            }
        }
        String val = get(cacheKey);
        return val != null ? val : loader.get();
    }

    boolean available() {
        return System.currentTimeMillis() >= unavailableUntil;
    }

    void markUnavailable(Exception e) {
        unavailableUntil = System.currentTimeMillis() + UNAVAILABLE_COOLDOWN_MS;
        log.warn("Redis 不可用，{} 秒内跳过{}（详情：{}）",
                UNAVAILABLE_COOLDOWN_MS / 1000, sceneName, e.getMessage());
    }

    private String tryLock(String lockKey, Duration lockTtl) {
        String token = UUID.randomUUID().toString();
        try {
            Boolean ok = redis.opsForValue().setIfAbsent(lockKey, token, lockTtl);
            return Boolean.TRUE.equals(ok) ? token : null;
        } catch (Exception e) {
            markUnavailable(e);
            return null;
        }
    }

    private boolean isLocked(String lockKey) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(lockKey));
        } catch (Exception e) {
            markUnavailable(e);
            return false;
        }
    }

    private void unlock(String lockKey, String token) {
        try {
            redis.execute(UNLOCK_SCRIPT, List.of(lockKey), token);
        } catch (Exception ignored) {
            // 锁会随 TTL 自动释放，这里失败无需处理
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
