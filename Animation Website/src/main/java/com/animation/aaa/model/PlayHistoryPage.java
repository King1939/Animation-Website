package com.animation.aaa.model;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 播放记录分页结果：分页信息 + 当前页记录（Item）。
 * 字段全部是上报时的快照，源站改名/下架也不影响历史列表展示。
 */
public record PlayHistoryPage(
        int total,
        int page,
        int size,
        List<Item> list
) {
    /**
     * 单条播放记录：封面 + 番剧名 + 集数 + 源名 + 播放进度。
     * 点击条目时用 ruleId + detailUrl 重新取分集，再按 episodeUrl 定位集号，positionSeconds 即续播进度。
     */
    public record Item(
            Long id,
            Integer subjectId,
            String animeName,
            String cover,
            Long ruleId,
            String ruleName,
            String detailUrl,
            String episodeName,
            String episodeUrl,
            Integer positionSeconds,
            Integer durationSeconds,
            LocalDateTime updateTime
    ) {}
}
