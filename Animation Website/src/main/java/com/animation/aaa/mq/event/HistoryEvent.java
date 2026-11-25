package com.animation.aaa.mq.event;

/**
 * 播放进度事件：接口只做参数校验就返回 200，进度由消费者合并后批量 upsert。
 * 字段都是服务端已校正/截断过的最终值，消费端不再二次校验。
 *
 * @param eventId         幂等标识（UUID）
 * @param username        用户名
 * @param subjectId       番剧 id
 * @param animeName       番剧名快照
 * @param cover           封面快照
 * @param ruleId          视频源规则 id
 * @param ruleName        源名快照
 * @param detailUrl       详情页地址
 * @param episodeName     集名快照
 * @param episodeUrl      该集地址
 * @param positionSeconds 播放到第几秒
 * @param durationSeconds 该集总时长（秒，0=未知）
 */
public record HistoryEvent(
        String eventId,
        String username,
        Integer subjectId,
        String animeName,
        String cover,
        Long ruleId,
        String ruleName,
        String detailUrl,
        String episodeName,
        String episodeUrl,
        int positionSeconds,
        int durationSeconds
) {
}