package com.animation.aaa.mq.consumer;

import com.animation.aaa.config.MqConfig;
import com.animation.aaa.mapper.UserConversationMapper;
import com.animation.aaa.mq.event.DmSentEvent;
import com.animation.aaa.service.NotificationService;
import com.animation.aaa.service.NotifyPushService;
import com.animation.aaa.utils.JsonUtil;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 私信副作用消费者：会话摘要 UPDATE、接收者未读 +1、实时推送。
 * 合并策略：同一会话在一批内只保留最后一条摘要（前者被后者的 UPDATE 覆盖，没有意义）；
 *          未读数按接收者累加后一次性调整；推送消息体逐条发送（每条都要显示）。
 * 容灾与隔离机制：
 *   1. 批处理上限 MAX_BATCH = 500 与队列上限 MAX_BUFFER_SIZE = 10,000，防止内存无界增长 OOM；
 *   2. 批量失败时自动降级为逐条 apply，隔离毒丸事件，让健康消息顺利通过；
 *   3. 记录事件重试批次，单条重试超限（3次）判定为毒丸，打印 log.error 并记录到 dm_side_effect_fail 表后丢弃，确保毒丸只阻塞自身。
 */
@Slf4j
@Component
public class DmSideEffectConsumer {

    private static final long FLUSH_MS = 200;
    /** 单批上限，和 NotifyPersistConsumer / HistoryPersistConsumer 对齐 */
    private static final int MAX_BATCH = 500;
    /** 内存缓冲上限，防止极端故障堆积导致 OOM */
    private static final int MAX_BUFFER_SIZE = 10_000;
    /** 单个事件最大重试次数，超限视为毒丸丢弃 */
    private static final int MAX_RETRIES = 3;

    private final UserConversationMapper convMapper;
    private final NotificationService notificationService;
    private final NotifyPushService pushService;
    private final List<EventItem> buffer = new ArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dm-flush");
        t.setDaemon(true);
        return t;
    });

    /**
     * 包装事件与重试计数，隔离毒丸
     */
    private static class EventItem {
        final DmSentEvent event;
        int retryCount;

        EventItem(DmSentEvent event) {
            this(event, 0);
        }

        EventItem(DmSentEvent event, int retryCount) {
            this.event = event;
            this.retryCount = retryCount;
        }
    }

    public DmSideEffectConsumer(UserConversationMapper convMapper, NotificationService notificationService,
                                NotifyPushService pushService) {
        this.convMapper = convMapper;
        this.notificationService = notificationService;
        this.pushService = pushService;
        scheduler.scheduleWithFixedDelay(this::flush, FLUSH_MS, FLUSH_MS, TimeUnit.MILLISECONDS);
    }

    @RabbitListener(queues = MqConfig.Q_DM)
    public void onMessage(Message message) {
        String json = new String(message.getBody(), StandardCharsets.UTF_8);
        DmSentEvent event = JsonUtil.fromJson(json, DmSentEvent.class);
        if (event == null) {
            return;
        }
        synchronized (buffer) {
            if (buffer.size() >= MAX_BUFFER_SIZE) {
                log.error("私信副作用缓冲队列已满({}条)，丢弃新事件以保护内存: eventId={}",
                        MAX_BUFFER_SIZE, event.eventId());
                return;
            }
            buffer.add(new EventItem(event));
        }
    }

    private void flush() {
        List<EventItem> batch = new ArrayList<>();
        synchronized (buffer) {
            if (buffer.isEmpty()) {
                return;
            }
            int take = Math.min(buffer.size(), MAX_BATCH);
            batch.addAll(buffer.subList(0, take));
            buffer.subList(0, take).clear();
        }

        try {
            // 正常路径：整批合并高效落库与推送
            applyBatch(batch);
        } catch (Exception e) {
            log.warn("私信副作用批量处理失败（批次大小={}），降级为逐条隔离重试: {}", batch.size(), e.getMessage());
            // 降级路径：逐条处理，隔离毒丸，保证正常的事件不会被卡死
            applyOneByOne(batch);
        }
    }

    /**
     * 批量合并落库（正常主路径）
     */
    private void applyBatch(List<EventItem> batch) {
        Map<Long, DmSentEvent> lastByConv = new LinkedHashMap<>();
        Map<String, Integer> unreadDelta = new LinkedHashMap<>();
        for (EventItem item : batch) {
            DmSentEvent e = item.event;
            lastByConv.put(e.conversationId(), e);
            unreadDelta.merge(e.receiver(), 1, Integer::sum);
        }
        lastByConv.values().forEach(e -> convMapper.updateLast(e.conversationId(), e.summary(), e.sender()));
        unreadDelta.forEach((receiver, delta) -> notificationService.incrDmBy(receiver, delta));
        batch.forEach(item -> pushService.sendDm(item.event.receiver(), item.event.sender(),
                item.event.messageId(), item.event.content(), item.event.createTime()));
    }

    /**
     * 降级处理：逐条 apply，成功的正常放行，失败的记录重试；超过上限直接记录失败并丢弃
     */
    private void applyOneByOne(List<EventItem> batch) {
        List<EventItem> reAddList = new ArrayList<>();
        for (EventItem item : batch) {
            try {
                applySingle(item.event);
            } catch (Exception ex) {
                item.retryCount++;
                if (item.retryCount >= MAX_RETRIES) {
                    log.error("私信副作用重试达上限({}次)，判定为毒丸并丢弃至 dm_side_effect_fail: eventId={}, convId={}, sender={}, receiver={}, error={}",
                            MAX_RETRIES, item.event.eventId(), item.event.conversationId(),
                            item.event.sender(), item.event.receiver(), ex.getMessage());
                    recordFailure(item.event, ex.getMessage());
                } else {
                    log.warn("私信副作用单条处理失败，将安排重试({}/{}): eventId={}, error={}",
                            item.retryCount, MAX_RETRIES, item.event.eventId(), ex.getMessage());
                    reAddList.add(item);
                }
            }
        }
        if (!reAddList.isEmpty()) {
            synchronized (buffer) {
                // 仅将重试未超限的事件放回队头，毒丸已剔除，正常的不再重复执行
                buffer.addAll(0, reAddList);
            }
        }
    }

    /**
     * 单条事件执行副作用
     */
    private void applySingle(DmSentEvent e) {
        convMapper.updateLast(e.conversationId(), e.summary(), e.sender());
        notificationService.incrDmBy(e.receiver(), 1);
        pushService.sendDm(e.receiver(), e.sender(), e.messageId(), e.content(), e.createTime());
    }

    /**
     * 毒丸隔离：记录到 dm_side_effect_fail 表供排查审计
     */
    private void recordFailure(DmSentEvent e, String errorMsg) {
        try {
            convMapper.insertFailLog(e.eventId(), e.conversationId(), e.sender(),
                    e.receiver(), e.content(), errorMsg);
        } catch (Exception ex) {
            log.warn("写入 dm_side_effect_fail 失败（请确认是否已执行 schema.sql 建表）: {}", ex.getMessage());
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
