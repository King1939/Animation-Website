package com.animation.aaa.model;

import java.util.List;

/**
 * 番剧详情页展示项（Bangumi 列表 + 详情接口合并数据，全部读自本地库 bgm_subject）。
 *
 * @param id           Bangumi subject ID
 * @param name         原始标题（日文/罗马音）
 * @param nameCn       简体中文标题（可能为 null）
 * @param cover        封面大图地址
 * @param summary      中文简介（详情接口补全，可能为 null = 尚未补全）
 * @param tags         中文标签列表（详情接口补全）
 * @param totalEpisodes 总集数（详情接口补全）
 * @param airDate      开播日期 yyyy-MM-dd
 * @param airWeekday   更新日 1-7
 * @param ratingScore  评分 0-10
 * @param ratingTotal  评分人数
 * @param ratingRank   Bangumi 排名（越小越热门）
 * @param wish         想看人数
 * @param doing        在看人数
 * @param collect      看过人数
 * @param hold         搁置人数
 * @param dropped      丢弃人数
 * @param bgmUrl       Bangumi 条目页外链（"更多信息"入口）
 * @param syncTime     最近同步时间（格式化字符串）
 * @param nextEpisodeAt 下一集预计更新时间（UTC 秒，按 airWeekday 推算到 JST 播出日当天结束；可能为 null）
 */
public record BgmDetail(Integer id,
                        String name,
                        String nameCn,
                        String cover,
                        String summary,
                        List<String> tags,
                        Integer totalEpisodes,
                        String airDate,
                        Integer airWeekday,
                        Double ratingScore,
                        Integer ratingTotal,
                        Integer ratingRank,
                        Integer wish,
                        Integer doing,
                        Integer collect,
                        Integer hold,
                        Integer dropped,
                        String bgmUrl,
                        String syncTime,
                        Long nextEpisodeAt) {
}
