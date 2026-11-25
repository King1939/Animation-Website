package com.animation.aaa.interceptor;

import com.animation.aaa.service.AccessTokenBlacklist;
import com.animation.aaa.utils.JwtUtils;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * JWT Token 拦截器：校验请求头 token，并把登录用户放入 request 属性 currentUser。
 * 免 token 路径已在 WebConfig 中通过 excludePathPatterns 排除，不会进入本拦截器。
 * 三道校验依次是：验签与过期 → 令牌类型（拒绝 refresh 冒充） → jti 是否已注销。
 * 方法：
 *   preHandle：请求处理前校验 token（通过放行，失败返回 401）
 *   writeUnauthorized：输出 401 未授权的 JSON 响应
 */
@Slf4j
@Component
public class TokenInterceptor implements HandlerInterceptor {

    private final AccessTokenBlacklist blacklist;

    public TokenInterceptor(AccessTokenBlacklist blacklist) {
        this.blacklist = blacklist;
    }

    /**
     * 请求处理之前执行
     * @return true 放行，false 拦截
     */
    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {

        String requestURI = request.getRequestURI();
        log.debug("拦截器捕获请求: {}", requestURI);

        // 1. 从请求头取 token（自定义 header 名称：token）
        String token = request.getHeader("token");
        if (token == null || token.isEmpty()) {
            log.warn("请求头中未携带 Token，拒绝访问: {}", requestURI);
            writeUnauthorized(response, "未提供登录令牌，请先登录");
            return false;
        }

        // 2. 解析一次就同时完成验签与过期校验（原来是 validateToken + parseToken 解析两遍）
        Claims claims;
        try {
            claims = JwtUtils.parseToken(token);
        } catch (Exception e) {
            log.warn("Token 解析失败: {}（{}）", requestURI, e.getMessage());
            writeUnauthorized(response, "令牌无效或已过期，请重新登录");
            return false;
        }

        // 3. 只认 Access Token：refresh 与 access 同密钥，只能靠 issuer 区分，
        //    不挡的话一张 7 天有效的 refresh 就是万能票
        if (!JwtUtils.isAccessToken(claims)) {
            log.warn("用非 Access Token 访问接口: {}", requestURI);
            writeUnauthorized(response, "令牌类型不正确，请重新登录");
            return false;
        }

        // 4. 已注销的令牌：签名与有效期都合法，但用户已经退出登录
        if (blacklist.contains(claims.getId())) {
            log.warn("已注销的 Token 仍在使用: user={} {}", claims.getSubject(), requestURI);
            writeUnauthorized(response, "登录已失效，请重新登录");
            return false;
        }

        // 将用户信息存入请求属性，方便后续 Controller 使用
        request.setAttribute("currentUser", claims.getSubject());
        log.debug("Token 校验通过，当前用户: {}", claims.getSubject());
        return true;
    }

    /**
     * 返回 401 未授权的 JSON 响应
     */
    private void writeUnauthorized(HttpServletResponse response, String message) throws Exception {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":401,\"msg\":\"" + message + "\"}");
    }
}
