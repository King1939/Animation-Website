package com.animation.aaa.model;

import java.util.List;

/**
 * 推荐候选池（缓存载荷）：一次计算出的全部推荐项（默认 72 条，前端按批切片）。
 * 只有候选池整体缓存，批次切换不再回源计算。
 *
 * @param coldStart 是否冷启动（全库热门池）
 * @param basis     画像摘要
 * @param items     排好序的推荐项
 */
public record RecommendPool(boolean coldStart, RecommendBasis basis, List<RecommendItem> items) {
}
