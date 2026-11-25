package com.animation.aaa.model;

import lombok.Data;

/**
 * 分类栏标签统计项：标签名 + 命中番剧数。
 * 数据源为物化表 bgm_tag_stat（由 bgm_anime_tag 按 tag 聚合得到），
 * 未建立快照时回退为关系表实时 GROUP BY。
 */
@Data
public class TagCount {

    private String tag;
    private Integer count;
}
