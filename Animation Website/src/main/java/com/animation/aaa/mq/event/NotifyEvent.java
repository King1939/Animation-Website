package com.animation.aaa.mq.event;

/**
 * 通知事件：回复/点赞/取消点赞，投递到q.notify.persist后批量落库
 *  * @param eventId   幂等标识（UUID），消费端可用于去重
 *  * @param action    reply（回复）/ like（点赞）/ unlike（取消点赞）
 *  * @param recipient 接收者用户名
 *  * @param actor     触发者用户名
 *  * @param commentId 新回复的评论 id（点赞时是目标评论 id）
 *  * @param subjectId 番剧 id
 *  * @param rootId    所属主评论 id
 *  * @param content   内容摘要（服务端会再截断到 60 字）
 */
public record NotifyEvent(
    String eventId,
    String action,
    String recipient,
    String actor,
    long commentId,
    int subjectId,
    Long rootId,
    String content
){
    public static final String REPLY = "reply";
    public static final String LIKE = "like";
    public static final String UNLIKE = "unlike";
}

