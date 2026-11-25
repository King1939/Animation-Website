package com.animation.aaa.interceptor;

import com.animation.aaa.handler.NotifyWebSocketHandler;
import com.animation.aaa.service.AccessTokenBlacklist;
import com.animation.aaa.utils.JwtUtils;
import io.jsonwebtoken.Claims;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * WebSocket 握手鉴权：浏览器原生 WebSocket 不能自定义请求头，
 * 因此 token 通过查询参数传入（/ws/notify?token=xxx），握手阶段校验后
 * 把用户名写入 session attributes，供 NotifyWebSocketHandler 使用。
 * 说明：TokenInterceptor 已通过 WebConfig 排除 /ws/**，不会重复校验，
 * 所以令牌类型与 jti 注销状态必须在这里也判一次，否则登出后仍能建立连接。
 * 方法：
 *   beforeHandshake：校验 query token，通过则写入 username 属性
 *   afterHandshake：无需处理
 */
@Slf4j
@Component
public class TokenHandshakeInterceptor implements HandshakeInterceptor {

    private final AccessTokenBlacklist blacklist;

    public TokenHandshakeInterceptor(AccessTokenBlacklist blacklist) {
        this.blacklist = blacklist;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String token = resolveToken(request);
        if (token == null || token.isEmpty()) {
            log.warn("WebSocket 握手缺少 token，拒绝连接");
            return false;
        }
        Claims claims;
        try {
            claims = JwtUtils.parseToken(token);
        } catch (Exception e) {
            log.warn("WebSocket 握手 token 无效: {}", e.getMessage());
            return false;
        }
        if (!JwtUtils.isAccessToken(claims)) {
            log.warn("WebSocket 握手使用了非 Access Token，拒绝连接");
            return false;
        }
        if (blacklist.contains(claims.getId())) {
            log.warn("WebSocket 握手使用了已注销的 token: user={}", claims.getSubject());
            return false;
        }
        attributes.put(NotifyWebSocketHandler.ATTR_USERNAME, claims.getSubject());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 无需处理
    }

    /** 从查询串取 token（?token=xxx）；兼容非 Servlet 容器的 URI 解析 */
    private String resolveToken(ServerHttpRequest request) {
        if (request instanceof ServletServerHttpRequest servletRequest) {
            return servletRequest.getServletRequest().getParameter("token");
        }
        String query = request.getURI().getQuery();
        if (query == null) {
            return null;
        }
        for (String kv : query.split("&")) {
            if (kv.startsWith("token=")) {
                return kv.substring("token=".length());
            }
        }
        return null;
    }
}
