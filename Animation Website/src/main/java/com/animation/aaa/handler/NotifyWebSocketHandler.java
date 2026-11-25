package com.animation.aaa.handler;

import com.animation.aaa.service.NotifyPushService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;

/**
 * 顶栏消息通知 WebSocket 处理器（端点 /ws/notify）。
 * 连接建立：登记到 pushService 并立即推一次未读数，保证重连后红点立刻对齐；
 * 心跳：前端定时发 "ping"，这里回 "pong"，防止代理把空闲连接掐掉；
 * 断开：从在线集合移除。
 * 方法：
 *   afterConnectionEstablished：登记连接 + 首帧未读数
 *   handleTextMessage：心跳应答
 *   afterConnectionClosed：注销连接
 *   handleTransportError：传输异常时关闭连接并注销
 */
@Slf4j
@Component
public class NotifyWebSocketHandler extends TextWebSocketHandler {

    /** 握手阶段由 TokenHandshakeInterceptor 写入的用户名 key */
    public static final String ATTR_USERNAME = "username";

    private final NotifyPushService pushService;

    public NotifyWebSocketHandler(NotifyPushService pushService) {
        this.pushService = pushService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        String username = usernameOf(session);
        if (username == null) {
            // 理论上握手拦截器已拦下，这里兜底避免匿名连接占用资源
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        pushService.register(username, session);
        // 连接一建立就对齐一次未读数（断线期间产生的消息靠这一步补上）
        pushService.sendNow(username);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        if ("ping".equals(message.getPayload())) {
            synchronized (session) {
                session.sendMessage(new TextMessage("pong"));
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String username = usernameOf(session);
        if (username != null) {
            pushService.unregister(username, session);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("WebSocket 传输异常: {}", exception.getMessage());
        String username = usernameOf(session);
        if (username != null) {
            pushService.unregister(username, session);
        }
        try {
            session.close(CloseStatus.SERVER_ERROR);
        } catch (IOException ignored) {
            // 连接已不可用，忽略
        }
    }

    private String usernameOf(WebSocketSession session) {
        Object v = session.getAttributes().get(ATTR_USERNAME);
        return v == null ? null : v.toString();
    }
}
