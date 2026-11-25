package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户番剧评论，对应 user_comment 表。
 * 支持楼中楼：root_id 指向所属主评论（主评论为 null），parent_id 指向直接回复的评论（主评论为 null）。
 * 主评论一人一条由业务层保证；回复不限条数。
 */
@Data
public class UserComment {

    private Long id;
    private String username;
    private Integer subjectId;
    /** 所属主评论 id（主评论为 null） */
    private Long rootId;
    /** 直接回复的评论 id（主评论为 null） */
    private Long parentId;
    /** 评分 0.5-5.0 星（0.5 步进；主评论必填，回复为 null） */
    private Double score;
    private String content;
    private LocalDateTime createTime;
}
