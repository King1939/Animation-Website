package com.animation.aaa.config;

import com.animation.aaa.handler.NotifyWebSocketHandler;
import com.animation.aaa.interceptor.TokenHandshakeInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WebSocket 配置：注册评论回复通知端点 /ws/notify。
 * 顶栏铃铛通过该端点接收“未读数变化”推送（握手 token 见 TokenHandshakeInterceptor）。
 * 方法：
 *   registerWebSocketHandlers：绑定处理器 + 握手鉴权拦截器 + 跨域白名单
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final NotifyWebSocketHandler notifyWebSocketHandler;
    private final TokenHandshakeInterceptor tokenHandshakeInterceptor;

    public WebSocketConfig(NotifyWebSocketHandler notifyWebSocketHandler,
                           TokenHandshakeInterceptor tokenHandshakeInterceptor) {
        this.notifyWebSocketHandler = notifyWebSocketHandler;
        this.tokenHandshakeInterceptor = tokenHandshakeInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(notifyWebSocketHandler, "/ws/notify")
                .addInterceptors(tokenHandshakeInterceptor)
                // 开发环境前端跑在 5173（Vite 代理后为同源），生产同源；放开来源便于直连调试
                .setAllowedOriginPatterns("*");
    }
}
