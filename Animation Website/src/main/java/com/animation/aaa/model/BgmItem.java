package com.animation.aaa.model;

/**
 * 番剧卡片展示项（首页当季新番、目录页列表共用；只含卡片需要的 9 个字段）。
 *
 * @param id          Bangumi subject ID（详情页路由参数）
 * @param name        原始标题（日文/罗马音）
 * @param nameCn      简体中文标题（可能为 null，前端回退 name）
 * @param cover       封面大图地址（lain.bgm.tv，浏览器直连）
 * @param airWeekday  更新日 1-7（周一~周日，可能为 null）
 * @param ratingScore Bangumi 评分 0-10（可能为 null）
 * @param ratingTotal 评分人数（热度指标）
 * @param doing       在看人数
 * @param airDate     开播日期 yyyy-MM-dd
 */
public record BgmItem(Integer id,
                      String name,
                      String nameCn,
                      String cover,
                      Integer airWeekday,
                      Double ratingScore,
                      Integer ratingTotal,
                      Integer doing,
                      String airDate) {
}
