package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Bangumi 当季番剧实体（表 bgm_subject）。
 * 主键 id 即 Bangumi subject ID（外部稳定 ID，非自增）。
 * 依赖 MyBatis 的 map-underscore-to-camel-case：name_cn -> nameCn。
 * 列表字段（name/cover/rating 等）由 /calendar 同步；
 * 详情字段（summary/tags/totalEpisodes/wish 等）由 /v0/subjects/{id} 补全。
 */
@Data
public class BgmSubject {

    private Integer id;
    private String name;
    private String nameCn;
    private String cover;
    private String summary;
    private String tags;
    private Integer totalEpisodes;
    private String airDate;
    private Integer airWeekday;
    private Double ratingScore;
    private Integer ratingTotal;
    private Integer ratingRank;
    private Integer wish;
    private Integer doing;
    private Integer collect;
    private Integer hold;
    private Integer dropped;
    private String bgmUrl;
    private LocalDateTime syncTime;
    private LocalDateTime detailSyncTime;
}
