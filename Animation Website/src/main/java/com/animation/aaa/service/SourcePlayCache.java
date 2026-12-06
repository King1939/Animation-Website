package com.animation.aaa.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;

/**
 * 播放直链缓存的 Redis 封装：同一集在一段时间内被反复点播时，不必每次都回源重新解析。
 * 并发未命中时通过互斥锁 + 双重检查防止热门新番开播瞬间大量请求同时抓取上游站点；
 * 只缓存「解析出的直链」，代理地址与签名交给 SourceSigner 现签：
 * 签名密钥不配置时启动随机生成，把 proxyUrl 一起缓存下来会在重启后留下一批必然 403 的地址。
 * TTL 取 10 分钟是折中——直链通常带时效签名，存的越久越容易缓存出一条已经失效的死链，
 * 因此 SourceService.play 额外支持 refresh 跳过缓存，前端播放失败时会用一次。
 * Redis 不可用时按 CatalogCountCache 同样方式熔断 30 秒，读写失败一律当作未命中。
 * 方法：
 *   get：读直链（未命中/故障/熔断中返回 null）
 *   put：写直链（故障或熔断中静默跳过）
 *   getOrLoad：带互斥锁的缓存读取，未命中时仅放行一个请求回源解析
 */
@Slf4j
@Component
public class SourcePlayCache {

    private static final String KEY_PREFIX = "anime:source:play:";
    private static final String LOCK_PREFIX = "anime:source:lock:";
    /** 失败占位值：防止无效播放地址在短期内反复穿透抓取上游站点 */
    static final String EMPTY_MARKER = "__EMPTY__";
    /** 直链保鲜期：够覆盖一次连续追剧，又不至于把时效签名存到过期 */
    private static final Duration TTL = Duration.ofMinutes(10);
    /** 解析失败占位短 TTL */
    private static final Duration EMPTY_TTL = Duration.ofSeconds(45);
    /** 锁持有上限：略高于单条规则超时时间（9s），防止进程异常退出造成死锁 */
    private static final Duration LOCK_TTL = Duration.ofSeconds(10);
    private static final long WAIT_INTERVAL_MS = 50;
    private static final int MAX_WAIT_ROUNDS = 20;
    /** 摘要保留 16 字节：播放页地址常带一长串签名参数，直接拼进 key 会过长 */
    private static final int DIGEST_BYTES = 16;

    private final RedisCacheSupport support;

    public SourcePlayCache(StringRedisTemplate redis) {
        this.support = new RedisCacheSupport(redis, log, "播放直链缓存");
    }

    /** 读直链；未命中、失败占位、Redis 故障或熔断中返回 null */
    public String get(Long ruleId, String playUrl) {
        String v = support.get(key(ruleId, playUrl));
        return EMPTY_MARKER.equals(v) ? null : v;
    }

    /** 写直链；Redis 故障或熔断中静默跳过 */
    public void put(Long ruleId, String playUrl, String direct) {
        support.put(key(ruleId, playUrl), direct, TTL);
    }

    /** 写入短暂失败占位标记（45 秒），防止无效地址反复打上游 */
    public void putEmpty(Long ruleId, String playUrl) {
        support.put(key(ruleId, playUrl), EMPTY_MARKER, EMPTY_TTL);
    }

    /** 读直链并在未命中时加互斥锁回源解析；若命中失败占位标记则返回 null */
    public String getOrLoad(Long ruleId, String playUrl, Supplier<String> loader) {
        String val = support.getOrLoad(
                key(ruleId, playUrl),
                lockKey(ruleId, playUrl),
                v -> EMPTY_MARKER.equals(v) ? EMPTY_TTL : TTL,
                LOCK_TTL,
                WAIT_INTERVAL_MS,
                MAX_WAIT_ROUNDS,
                () -> {
                    String loaded = loader.get();
                    return (loaded == null || loaded.isBlank()) ? EMPTY_MARKER : loaded;
                });
        return EMPTY_MARKER.equals(val) ? null : val;
    }

    private static String key(Long ruleId, String playUrl) {
        return KEY_PREFIX + ruleId + ":" + digest(playUrl);
    }

    private static String lockKey(Long ruleId, String playUrl) {
        return LOCK_PREFIX + ruleId + ":" + digest(playUrl);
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
}
