package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 顶栏铃铛的消息列表项，对应 user_notification 表 + 关联展示字段。
 * actorName：回复人显示名（优先 user.nickname，未设置回退 username）；
 * subjectName：番剧名（优先 bgm_anime.name_cn / bgm_subject.name_cn）；
 * readFlag：0 未读、1 已读（前端点击条目后置 1）。
 */
@Data
public class NotificationView {

    private Long id;
    /** 通知类型：reply */
    private String type;
    /** 触发者用户名 */
    private String actorUsername;
    /** 触发者显示名（昵称优先） */
    private String actorName;
    /** 触发者头像 URL */
    private String actorAvatar;
    /** 番剧 subject ID（点击跳详情页） */
    private Integer subjectId;
    /** 番剧显示名（点击跳详情页用） */
    private String subjectName;
    /** 回复内容摘要 */
    private String content;
    /** 0 未读 1 已读 */
    private Integer readFlag;
    private LocalDateTime createTime;
}
