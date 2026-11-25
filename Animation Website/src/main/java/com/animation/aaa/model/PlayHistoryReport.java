package com.animation.aaa.model;

/**
 * 播放进度上报请求：观看页在播放中（每 5 秒）与暂停/播完/关页面时提交。
 * 字段都是快照，服务端只做范围校正后整行写入 user_play_history。
 *
 * @param subjectId       Bangumi subject ID（前端观看页路由上的番剧 id）
 * @param animeName       番剧名（源站搜索关键词或本站详情标题）
 * @param cover           封面地址（本站封面，用于历史列表）
 * @param ruleId          视频源规则 id
 * @param ruleName        源名（列表展示「来自哪个源」）
 * @param detailUrl       搜索结果里的详情页地址（续播时用它重取分集）
 * @param episodeName     集名（如 第01集）
 * @param episodeUrl      该集在分集列表里的地址（续播时按它定位集号）
 * @param positionSeconds 播放到第几秒
 * @param durationSeconds 该集总时长（秒，未知传 0）
 */
public record PlayHistoryReport(
        Integer subjectId,
        String animeName,
        String cover,
        Long ruleId,
        String ruleName,
        String detailUrl,
        String episodeName,
        String episodeUrl,
        Integer positionSeconds,
        Integer durationSeconds
) {
}
