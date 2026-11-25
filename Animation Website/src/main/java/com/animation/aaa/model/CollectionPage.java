package com.animation.aaa.model;

import java.util.List;

/**
 * 我的追番分页结果：分页信息 + 当前页追番项（CollectionItem）。
 */
public record CollectionPage(
        int total,
        int page,
        int size,
        List<CollectionItem> list
) {
    /**
     * 单条追番项。
     */
    public record CollectionItem(
            Integer subjectId,
            String status,
            String name,
            String nameCn,
            String cover,
            Double ratingScore,
            Integer airWeekday,
            Integer totalEpisodes
    ) {}
}
