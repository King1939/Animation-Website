package com.animation.aaa.mq.consumer;

import com.animation.aaa.config.MqConfig;
import com.animation.aaa.mq.event.NotifyEvent;
import com.animation.aaa.service.NotificationService;
import com.animation.aaa.utils.JsonUtil;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 通知落库消费者：消息只做「解析 + 入内存 buffer」，由定时 flusher 批量写库。
 * 为什么不在 onMessage 里直接写库：批量 INSERT 才能把「500 人点赞同一条评论」从 500 条 SQL 压成 1 条；
 * 同时 flush 是单线程固定周期，天然限制了打到 MySQL 的并发。
 * 可靠性：onMessage 正常返回即 ack（框架 AUTO 模式），异常则按 yml 的 retry 重试 3 次后进 DLX。
 *         buffer 在内存里，进程崩溃会丢最后 200ms 的批次 —— 可接受（红点由对账任务修正）。
 * 方法：
 *   onMessage：反序列化并入队
 *   flush：批量落库
 *   shutdown：停机前把剩余事件刷干净
 */
@Slf4j
@Component
public class NotifyPersistConsumer {

    /** flush 周期：200ms 内有新事件就写一批 */
    private static final long FLUSH_MS = 200;
    /** 单批上限，避免一条 SQL 过长 */
    private static final int MAX_BATCH = 500;

    private final NotificationService notificationService;
    private final List<NotifyEvent> buffer = new ArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "notify-flush");
        t.setDaemon(true);
        return t;
    });

    public NotifyPersistConsumer(NotificationService notificationService) {
        this.notificationService = notificationService;
        scheduler.scheduleWithFixedDelay(this::flush, FLUSH_MS, FLUSH_MS, TimeUnit.MILLISECONDS);
    }

    @RabbitListener(queues = MqConfig.Q_NOTIFY)
    public void onMessage(Message message) {
        String json = new String(message.getBody(), StandardCharsets.UTF_8);
        NotifyEvent event = JsonUtil.fromJson(json, NotifyEvent.class);
        synchronized (buffer) {
            buffer.add(event);
        }
    }

    private void flush() {
        List<NotifyEvent> batch = new ArrayList<>();
        synchronized (buffer) {
            if (buffer.isEmpty()) {
                return;
            }
            int take = Math.min(buffer.size(), MAX_BATCH);
            batch.addAll(buffer.subList(0, take));
            buffer.subList(0, take).clear();
        }
        try {
            notificationService.applyBatch(batch);
        } catch (Exception e) {
            // 放回队头，下一轮重试；持续失败会体现在日志与队列堆积告警里
            synchronized (buffer) {
                buffer.addAll(0, batch);
            }
            log.error("通知批量落库失败，{} 条已回填待重试: {}", batch.size(), e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdown();
        try {
            scheduler.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        flush();
    }
}