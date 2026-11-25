package com.animation.aaa.service;

import com.animation.aaa.utils.JwtUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Refresh Token 白名单（Redis）：一个用户同时只保留一个有效的刷新凭证。
 * 方法：
 *   save：登录 / 刷新成功后写入（TTL 与 Refresh Token 有效期一致）
 *   matches：校验手中的 refresh token 是不是当前有效的那一个
 *   remove：退出登录时删除
 */
@Slf4j
@Component
public class RefreshTokenStore {

    private static final String KEY_PREFIX = "user:refresh:";

    private final StringRedisTemplate redis;

    public RefreshTokenStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 写入当前有效的 refresh jti（同一用户再次登录取代旧的，旧设备随即失效） */
    public void save(String username, String jti) {
        if (username == null || jti == null) {
            return;
        }
        try {
            redis.opsForValue().set(key(username), jti, Duration.ofSeconds(JwtUtils.refreshTtlSeconds()));
        } catch (Exception e) {
            // Redis 挂了不阻断登录：代价是这次刷新会被当成无效凭证，用户重新登录即可
            log.warn("Refresh Token 落库失败 username={}（{}）", username, e.getMessage());
        }
    }

    /** 是否仍是当前有效的 refresh；Redis 不可用时按失效处理，安全优先 */
    public boolean matches(String username, String jti) {
        if (username == null || jti == null) {
            return false;
        }
        try {
            String current = redis.opsForValue().get(key(username));
            return jti.equals(current);
        } catch (Exception e) {
            log.warn("Refresh Token 校验失败 username={}（{}）", username, e.getMessage());
            return false;
        }
    }

    /** 退出登录：删除白名单，手里的 refresh 立刻作废 */
    public void remove(String username) {
        if (username == null) {
            return;
        }
        try {
            redis.delete(key(username));
        } catch (Exception e) {
            log.warn("Refresh Token 删除失败 username={}（{}）", username, e.getMessage());
        }
    }

    private static String key(String username) {
        return KEY_PREFIX + username;
    }
}
