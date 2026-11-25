package com.animation.aaa.mq.consumer;

import com.animation.aaa.mapper.UserPlayHistoryMapper;
import com.animation.aaa.mapper.UserPlayHistoryMapper.HistoryUpsertRow;
import com.animation.aaa.config.MqConfig;
import com.animation.aaa.mq.event.HistoryEvent;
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
 * 播放进度消费者：同一 (username, subjectId) 在 1 秒窗口内只保留最后一条进度，再批量 upsert。
 * 定位：观看页每 5 秒上报一次，写次数 = 在线人数 / 5；合并后写次数 = 在线人数 / 秒 × 窗口，
 *       实际效果是「一个人 1 秒内的多次上报只落一次库」。
 * 方法：
 *   onMessage：反序列化并入队
 *   flush：按 key 去重后批量 upsert
 *   shutdown：停机前刷干净（关页时的 keepalive 上报也靠这一步落地）
 */
@Slf4j
@Component
public class HistoryPersistConsumer {

    private static final long FLUSH_MS = 1000;
    private static final int MAX_BATCH = 500;

    private final UserPlayHistoryMapper mapper;
    private final List<HistoryEvent> buffer = new ArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "history-flush");
        t.setDaemon(true);
        return t;
    });

    public HistoryPersistConsumer(UserPlayHistoryMapper mapper) {
        this.mapper = mapper;
        scheduler.scheduleWithFixedDelay(this::flush, FLUSH_MS, FLUSH_MS, TimeUnit.MILLISECONDS);
    }

    @RabbitListener(queues = MqConfig.Q_HISTORY)
    public void onMessage(Message message) {
        String json = new String(message.getBody(), StandardCharsets.UTF_8);
        HistoryEvent event = JsonUtil.fromJson(json, HistoryEvent.class);
        synchronized (buffer) {
            buffer.add(event);
        }
    }

    private void flush() {
        List<HistoryEvent> batch = new ArrayList<>();
        synchronized (buffer) {
            if (buffer.isEmpty()) {
                return;
            }
            int take = Math.min(buffer.size(), MAX_BATCH);
            batch.addAll(buffer.subList(0, take));
            buffer.subList(0, take).clear();
        }
        // 同一 (用户, 番剧) 只保留最后一条：进度以最后一次为准
        Map<String, HistoryEvent> last = new LinkedHashMap<>();
        for (HistoryEvent e : batch) {
            last.put(e.username() + "|" + e.subjectId(), e);
        }
        List<HistoryUpsertRow> rows = new ArrayList<>(last.size());
        for (HistoryEvent e : last.values()) {
            HistoryUpsertRow r = new HistoryUpsertRow();
            r.setUsername(e.username());
            r.setSubjectId(e.subjectId());
            r.setAnimeName(e.animeName());
            r.setCover(e.cover());
            r.setRuleId(e.ruleId());
            r.setRuleName(e.ruleName());
            r.setDetailUrl(e.detailUrl());
            r.setEpisodeName(e.episodeName());
            r.setEpisodeUrl(e.episodeUrl());
            r.setPositionSeconds(e.positionSeconds());
            r.setDurationSeconds(e.durationSeconds());
            rows.add(r);
        }
        try {
            mapper.upsertBatch(rows);
        } catch (Exception e) {
            synchronized (buffer) {
                buffer.addAll(0, batch);
            }
            log.error("播放进度批量落库失败，{} 条已回填待重试: {}", batch.size(), e.getMessage());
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