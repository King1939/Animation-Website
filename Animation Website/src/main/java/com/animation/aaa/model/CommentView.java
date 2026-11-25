package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 详情页评论展示项（扁平结构，前端按 rootId/parentId 组装楼层树）。
 * nickname：优先取 user.nickname，未设置时回退 username（SQL 中已 COALESCE）。
 * replyToName：被直接回复者的显示名（回复时前端展示“回复 @xxx”，主评论为 null）。
 */
@Data
public class CommentView {

    private Long id;
    private String username;
    private String nickname;
    private Integer subjectId;
    /** 所属主评论 id（主评论为 null） */
    private Long rootId;
    /** 直接回复的评论 id（主评论为 null） */
    private Long parentId;
    /** 评分 0.5-5.0 星（回复为 null） */
    private Double score;
    private String content;
    private LocalDateTime createTime;
    /** 点赞数 */
    private Integer likeCount;
    /** 当前登录用户是否已点赞（未登录/未赞为 false） */
    private Boolean liked;
    /** 被回复者显示名（主评论为 null） */
    private String replyToName;
}
