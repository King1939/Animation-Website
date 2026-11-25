package com.animation.aaa.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Access Token 黑名单（Redis）：按 jti 记录已注销的令牌，TTL 取该令牌的剩余有效期。
 * 为什么需要它：JWT 是自包含的，服务端不存会话，签出去的令牌在 exp 之前无法收回；
 * 退出登录若不记 jti，手里的 access 仍能调用接口直到过期。
 * 为什么 TTL 用剩余有效期：令牌一过期，验签就会拒绝，条目留着只是白占内存。
 * 与 RefreshTokenStore 方向相反：那边是白名单（必须存在才有效），这边是黑名单（存在即失效）。
 * 方法：
 *   revoke：注销一个 jti（幂等，重复写入只是重设一次 TTL）
 *   contains：判断是否已注销；Redis 故障时按未注销处理
 */
@Slf4j
@Component
public class AccessTokenBlacklist {

    private static final String KEY_PREFIX = "auth:blacklist:";

    private final StringRedisTemplate redis;

    public AccessTokenBlacklist(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 注销令牌：ttlSeconds 由调用方按 exp 计算，<= 0 表示已过期，无需记录 */
    public void revoke(String jti, long ttlSeconds) {
        if (jti == null || jti.isBlank() || ttlSeconds <= 0) {
            return;
        }
        try {
            redis.opsForValue().set(key(jti), "1", Duration.ofSeconds(ttlSeconds));
        } catch (Exception e) {
            // 写不进去的后果只是这次登出不即时（最多 15 分钟），日志里留痕
            log.warn("Access Token 黑名单写入失败 jti={}（{}）", jti, e.getMessage());
        }
    }

    /**
     * 是否已注销。
     * Redis 故障时选择放行：黑名单的作用是「提前作废」，它的兜底始终是 exp；
     * 若这里改成一失败就拒绝，Redis 抖一下全站已登录用户都会被踢下线，代价大于收益。
     */
    public boolean contains(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(jti)));
        } catch (Exception e) {
            log.warn("Access Token 黑名单查询失败，本次按未注销处理（{}）", e.getMessage());
            return false;
        }
    }

    private static String key(String jti) {
        return KEY_PREFIX + jti;
    }
}
