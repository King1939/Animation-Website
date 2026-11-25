package com.animation.aaa.service;

import com.animation.aaa.config.MqConfig;
import com.animation.aaa.mapper.UserPlayHistoryMapper;
import com.animation.aaa.mapper.UserPlayHistoryMapper.HistoryRow;
import com.animation.aaa.model.PlayHistoryPage;
import com.animation.aaa.model.PlayHistoryPage.Item;
import com.animation.aaa.model.PlayHistoryReport;
import com.animation.aaa.mq.MqPublisher;
import com.animation.aaa.mq.event.HistoryEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * 播放记录服务：维护 user_play_history 表（一人一部番一条，重复上报覆盖进度）。
 * 方法：
 *   report：上报播放进度（集号/进度/源任一变化都整行覆盖，非法值抛 IllegalArgumentException）
 *   one：查询某部番的续播记录（观看页进入时读进度，无记录返回 null）
 *   list：分页查询播放记录（最近观看倒序）
 *   remove：删除一部番的记录
 *   clear：清空当前用户全部记录
 */
@Slf4j
@Service
public class PlayHistoryService {

    private final UserPlayHistoryMapper mapper;
    private final MqPublisher publisher;

    public PlayHistoryService(UserPlayHistoryMapper mapper,
                              MqPublisher publisher) {
        this.mapper = mapper;
        this.publisher = publisher;
    }

    /**
     * 上报播放进度：只做校验与字段校正，随后投递 MQ 立即返回。
     * 进度属于「可最终一致」的数据，丢几秒无影响；MQ 不可用时回落成同步 upsert。
     */
    public void report(String username, PlayHistoryReport req) {
        if (req == null || req.subjectId() == null || req.subjectId() <= 0) {
            throw new IllegalArgumentException("缺少番剧 id");
        }
        if (req.ruleId() == null) {
            throw new IllegalArgumentException("缺少视频源 id");
        }
        int position = req.positionSeconds() == null ? 0 : Math.max(0, req.positionSeconds());
        int duration = req.durationSeconds() == null ? 0 : Math.max(0, req.durationSeconds());
        String animeName = cut(req.animeName(), 255);
        String cover = cut(req.cover(), 512);
        String ruleName = cut(req.ruleName(), 100);
        String detailUrl = cut(req.detailUrl(), 1000);
        String episodeName = cut(req.episodeName(), 255);
        String episodeUrl = cut(req.episodeUrl(), 1000);

        HistoryEvent event = new HistoryEvent(UUID.randomUUID().toString(), username, req.subjectId(),
                animeName, cover, req.ruleId(), ruleName, detailUrl, episodeName, episodeUrl,
                position, duration);
        if (publisher.publish(MqConfig.RK_HISTORY, event)) {
            return;
        }
        // 降级：直接写库
        mapper.upsert(username, req.subjectId(), animeName, cover, req.ruleId(), ruleName,
                detailUrl, episodeName, episodeUrl, position, duration);
    }

    /**
     * 查询某部番的续播记录（无记录返回 null）。
     */
    public Item one(String username, Integer subjectId) {
        if (subjectId == null || subjectId <= 0) {
            return null;
        }
        HistoryRow row = mapper.selectOne(username, subjectId);
        return row == null ? null : toItem(row);
    }

    /**
     * 分页查询播放记录。
     */
    public PlayHistoryPage list(String username, int page, int size) {
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int total = mapper.countByUser(username);
        List<Item> items = total == 0
                ? List.of()
                : mapper.selectPaged(username, (p - 1) * s, s).stream()
                        .map(PlayHistoryService::toItem).toList();
        return new PlayHistoryPage(total, p, s, items);
    }

    /**
     * 删除一部番的记录。
     */
    public void remove(String username, Integer subjectId) {
        if (subjectId == null || subjectId <= 0) {
            throw new IllegalArgumentException("缺少番剧 id");
        }
        mapper.delete(username, subjectId);
    }

    /**
     * 清空当前用户全部记录。
     */
    public int clear(String username) {
        return mapper.deleteAll(username);
    }

    private static Item toItem(HistoryRow r) {
        return new Item(
                r.getId(), r.getSubjectId(), r.getAnimeName(), r.getCover(),
                r.getRuleId(), r.getRuleName(), r.getDetailUrl(),
                r.getEpisodeName(), r.getEpisodeUrl(),
                r.getPositionSeconds(), r.getDurationSeconds(), r.getUpdateTime()
        );
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
