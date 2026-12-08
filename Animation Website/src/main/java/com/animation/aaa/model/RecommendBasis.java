package com.animation.aaa.model;

import java.util.List;

/**
 * 推荐画像摘要（页面顶部展示）：数据来源条数 + 画像主标签。
 *
 * @param collected 参与计算的追番条数
 * @param played    参与计算的播放历史条数
 * @param tags      画像主标签（按权重倒序，最多 6 个）
 */
public record RecommendBasis(int collected, int played, List<String> tags) {
}
