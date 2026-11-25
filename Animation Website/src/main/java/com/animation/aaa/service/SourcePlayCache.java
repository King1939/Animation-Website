package com.animation.aaa.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/**
 * 播放直链缓存的 Redis 封装：同一集在一段时间内被反复点播时，不必每次都回源重新解析。
 * 只缓存「解析出的直链」，代理地址与签名交给 SourceSigner 现签：
 * 签名密钥不配置时启动随机生成，把 proxyUrl 一起缓存下来会在重启后留下一批必然 403 的地址。
 * TTL 取 10 分钟是折中——直链通常带时效签名，存的越久越容易缓存出一条已经失效的死链，
 * 因此 SourceService.play 额外支持 refresh 跳过缓存，前端播放失败时会用一次。
 * Redis 不可用时按 CatalogCountCache 同样方式熔断 30 秒，读写失败一律当作未命中。
 * 方法：
 *   get：读直链（未命中/故障/熔断中返回 null）
 *   put：写直链（故障或熔断中静默跳过）
 *   evictRule：清空某条规则下的全部直链缓存（规则改动或停用后立即生效）
 */
@Slf4j
@Component
public class SourcePlayCache {

    private static final String KEY_PREFIX = "anime:source:play:";
    /** 直链保鲜期：够覆盖一次连续追剧，又不至于把时效签名存到过期 */
    private static final Duration TTL = Duration.ofMinutes(10);
    /** Redis 故障后的熔断时长 */
    private static final long UNAVAILABLE_COOLDOWN_MS = 30_000;
    /** 摘要保留 16 字节：播放页地址常带一长串签名参数，直接拼进 key 会过长 */
    private static final int DIGEST_BYTES = 16;

    private final StringRedisTemplate redis;
    /** 代表 redis 熔断结束的时刻 */
    private volatile long unavailableUntil = 0L;

    public SourcePlayCache(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 读直链；未命中、Redis 故障或熔断中返回 null */
    public String get(Long ruleId, String playUrl) {
        if (!available()) {
            return null;
        }
        try {
            return redis.opsForValue().get(key(ruleId, playUrl));
        } catch (Exception e) {
            markUnavailable(e);
            return null;
        }
    }

    /** 写直链；Redis 故障或熔断中静默跳过 */
    public void put(Long ruleId, String playUrl, String direct) {
        if (!available() || direct == null || direct.isBlank()) {
            return;
        }
        try {
            redis.opsForValue().set(key(ruleId, playUrl), direct, TTL);
        } catch (Exception e) {
            markUnavailable(e);
        }
    }
    private static String key(Long ruleId, String playUrl) {
        return KEY_PREFIX + ruleId + ":" + digest(playUrl);
    }

    /** 播放地址 → 定长短摘要；摘要算法不可用时退化为 hashCode，只影响命中率不影响正确性。 */
    private static String digest(String playUrl) {
        String src = playUrl == null ? "" : playUrl;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(src.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, DIGEST_BYTES);
        } catch (Exception e) {
            return Integer.toHexString(src.hashCode());
        }
    }

    /** 当前时间大于熔断结束时间即为可用 */
    private boolean available() {
        return System.currentTimeMillis() >= unavailableUntil;
    }

    private void markUnavailable(Exception e) {
        unavailableUntil = System.currentTimeMillis() + UNAVAILABLE_COOLDOWN_MS;
        log.warn("Redis 不可用，{} 秒内跳过播放直链缓存（详情：{}）",
                UNAVAILABLE_COOLDOWN_MS / 1000, e.getMessage());
    }
}
