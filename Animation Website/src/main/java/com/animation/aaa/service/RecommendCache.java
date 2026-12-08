package com.animation.aaa.service;

import com.animation.aaa.model.RecommendPool;
import com.animation.aaa.utils.JsonUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 推荐结果缓存：只缓存「算好的候选池」，换一批只在内存里切片，不重新计算。
 *
 * <p>两级缓存：
 * <ul>
 *   <li>{@code anime:rec:pool:{username}}：按用户缓存 5 分钟，收藏增删改立即删除；</li>
 *   <li>{@code anime:rec:hot}：全库热门池 30 分钟，全局共享。</li>
 * </ul>
 * 读写全部走 RedisCacheSupport：Redis 故障时熔断 30 秒并直接实时计算，接口不报错、只是变慢。
 *
 * 方法：
 *   getPool：读用户候选池（未命中时回源计算并写入）
 *   getHot：读全局热门池（未命中时回源计算并写入）
 *   evict：清掉某用户的候选池（收藏变更时调用）
 */
@Slf4j
@Component
public class RecommendCache {

    private static final String POOL_PREFIX = "anime:rec:pool:";
    private static final String POOL_LOCK_PREFIX = "anime:rec:pool:lock:";
    private static final String HOT_KEY = "anime:rec:hot";
    private static final String HOT_LOCK_KEY = "anime:rec:hot:lock";

    private static final Duration POOL_TTL = Duration.ofMinutes(5);
    private static final Duration HOT_TTL = Duration.ofMinutes(30);
    private static final Duration LOCK_TTL = Duration.ofSeconds(5);
    private static final long WAIT_INTERVAL_MS = 50;
    private static final int MAX_WAIT_ROUNDS = 4;

    private final StringRedisTemplate redis;
    private final RedisCacheSupport support;

    public RecommendCache(StringRedisTemplate redis) {
        this.redis = redis;
        this.support = new RedisCacheSupport(redis, log, "推荐结果缓存");
    }

    /** 读用户候选池；未命中/Redis 故障时用 loader 实时计算（带互斥锁防击穿） */
    public RecommendPool getPool(String username, Supplier<RecommendPool> loader) {
        return load(POOL_PREFIX + username, POOL_LOCK_PREFIX + username, POOL_TTL, loader);
    }

    /** 读全局热门池；未命中/Redis 故障时用 loader 实时计算 */
    public RecommendPool getHot(Supplier<RecommendPool> loader) {
        return load(HOT_KEY, HOT_LOCK_KEY, HOT_TTL, loader);
    }

    /** 收藏变更后立即失效该用户的候选池（播放历史靠 5 分钟 TTL，避免每 5 秒上报都清缓存） */
    public void evict(String username) {
        if (username == null || username.isBlank() || !support.available()) {
            return;
        }
        try {
            redis.delete(POOL_PREFIX + username);
        } catch (Exception e) {
            support.markUnavailable(e);
        }
    }

    private RecommendPool load(String key, String lockKey, Duration ttl, Supplier<RecommendPool> loader) {
        String json;
        try {
            json = support.getOrLoad(key, lockKey, ttl, LOCK_TTL, WAIT_INTERVAL_MS, MAX_WAIT_ROUNDS,
                    () -> JsonUtil.toJson(loader.get()));
        } catch (Exception e) {
            // 序列化/回源异常不影响接口：直接实时计算一次
            log.warn("推荐候选池读取失败，改为实时计算: {}", e.getMessage());
            return loader.get();
        }
        if (json == null || json.isBlank()) {
            return loader.get();
        }
        try {
            RecommendPool pool = JsonUtil.fromJson(json, RecommendPool.class);
            return pool == null ? loader.get() : pool;
        } catch (Exception e) {
            log.warn("推荐候选池反序列化失败（按未命中处理）: {}", e.getMessage());
            return loader.get();
        }
    }
}
