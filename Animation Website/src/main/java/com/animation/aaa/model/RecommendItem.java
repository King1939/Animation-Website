package com.animation.aaa.model;

import java.util.List;

/**
 * 推荐页单张卡片：卡片展示字段 + 命中标签 + 推荐理由。
 *
 * @param id          Bangumi subject ID（详情页路由参数）
 * @param name        原始标题
 * @param nameCn      中文标题（可能为 null，前端回退 name）
 * @param cover       封面地址
 * @param ratingScore Bangumi 评分
 * @param ratingTotal 评分人数（热度）
 * @param tags        命中的题材标签（主标签在前，最多 2 个）
 * @param reason      推荐理由文案（如「你常看「科幻」」）
 * @param reasonType  理由类型：tag / cf / hot（前端按类型配色）
 */
public record RecommendItem(Integer id,
                            String name,
                            String nameCn,
                            String cover,
                            Double ratingScore,
                            Integer ratingTotal,
                            List<String> tags,
                            String reason,
                            String reasonType) {
}
