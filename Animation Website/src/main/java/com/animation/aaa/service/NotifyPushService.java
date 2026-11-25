package com.animation.aaa.service;

import com.animation.aaa.model.MessageView;
import com.animation.aaa.utils.JsonUtil;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

/**
 * WebSocket推送，200ms去抖
 * 方法：
 *  register / unregister ：连接登记与注销
 *  sendNow：立即推一次当前未读数
 *  request：异步去抖推送
 *  sendTo：向指定用户直推任意payload（私信实时信息）
 *  onlineUsers：当前本机在线的用户名集合
 */
@Slf4j
@Component
public class NotifyPushService {
    //去抖时间
    private static final long DEBOUNCE_MS = 200;
    //扫描周期
    private static final long SCAN_MS = 100;
    private final UnreadCounter unreadCounter;
    //username->当前的WebSocket连接
    private final Map<String, Set<WebSocketSession>> online = new ConcurrentHashMap<>();
    //username->去抖到期时刻
    private final Map<String, Long> pending = new ConcurrentHashMap<>();
    //单线程定时调度线程池
    private final ScheduledExecutorService scheduler = Executors.
            newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ws-push");
                t.setDaemon(true);  //JVM只要还有线程在跑就不会退出
                return t;
            });

    public NotifyPushService(UnreadCounter unreadCounter) {
        this.unreadCounter = unreadCounter;
        //每隔100秒调用一次flushPending方法
        scheduler.scheduleWithFixedDelay(this::flushPending, SCAN_MS, SCAN_MS, TimeUnit.MILLISECONDS);
        /*  ================= 连接管理 ======================*/
    }

    public void register(String username, WebSocketSession session) {
        //如果online里已有这个用户连接的集合，直接取得并返回，没有则新建一个集合存入Map，再返回
        online.computeIfAbsent(username, k -> new CopyOnWriteArraySet<>()).add(session);
        log.info("WebSocket 已连接： user={} 当前连接数={}", username, online.get(username).size());
    }

    public void unregister(String username, WebSocketSession session) {
        online.computeIfPresent(username, (k,set) -> {
                    set.remove(session);
                    if (set.isEmpty()) {
                        pending.remove(username);
                        return null;
                    }
                    return set;
                });
        log.info("WebSocket 已断开: user={}", username);
    }

    public Set<String> onlineUsers() {
        return online.keySet();
    }

    /* =================== 推送 ====================*/
    //立即推送当前未读数（建联首帧率时执行）
    public void sendNow(String username) {
        sendTo(username, unreadPayload(username));
    }

    //去抖推送：加入到排队队列
    public void request(String username) {
        if (!online.containsKey(username)) {
            return;
        }
        pending.put(username, System.currentTimeMillis() + DEBOUNCE_MS);
    }

    public boolean sendTo(String username, String payload) {
        Set<WebSocketSession> set = online.get(username);
        if (set == null || set.isEmpty()) {
            return false;
        }
        boolean sent = false;
        for (WebSocketSession s : set) {
            if (!s.isOpen()) {
                set.remove(s);
                continue;
            }
            try{
                //同一条连接可能被多线程同时使用，发送需要串行化
                synchronized (s){
                    s.sendMessage(new TextMessage(payload));
                }
                sent = true;
            } catch (Exception e){
                set.remove(s);
                log.warn("推送失败，已移除连接 user={}: {}", username, e.getMessage());
            }
        }
        return sent;
    }
    private String unreadPayload(String username) {
        return "{\"type\":\"unread\",\"count\":" + unreadCounter.total(username) + "}";
    }

    private void flushPending() {
        long now = System.currentTimeMillis();
        for (String username : pending.keySet()) {
            Long deadline = pending.get(username);
            if (deadline == null || deadline > now) {
                continue;
            }
            if (pending.remove(username) != null) {
                try {
                    sendNow(username);
                } catch (Exception e) {
                    log.warn("去抖推送失败 user={}: {}", username, e.getMessage());
                }
            }
        }
    }
    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }

    /**
     * 私信实时推送：payload 为 {"type":"dm","from":"xxx","msg":{...}}。
     * 前端 ChatView 收到后直接追加气泡，不再 3 秒轮询。
     */
    public void sendDm(String receiver, String from, long messageId, String content, LocalDateTime createTime) {
        MessageView view = new MessageView();
        view.setId(messageId);
        view.setSender(from);
        view.setContent(content);
        view.setCreateTime(createTime);
        // 接收方看到的气泡永远在左侧
        view.setMine(false);
        String payload = "{\"type\":\"dm\",\"from\":\"" + from + "\",\"msg\":" + JsonUtil.toJson(view) + "}";
        sendTo(receiver, payload);
    }
}
