package com.animation.aaa.model;

import java.util.List;

/**
 * 推荐列表接口返回体：当前批次 + 分页信息 + 画像摘要 + 本批推荐项。
 *
 * @param batch        当前批次（从 1 起）
 * @param totalBatches 总批数（至少 1）
 * @param size         每批条数
 * @param coldStart    是否冷启动（无用户信号，返回全库热门）
 * @param basis        画像摘要
 * @param list         当前批次的推荐项
 */
public record RecommendPage(int batch,
                            int totalBatches,
                            int size,
                            boolean coldStart,
                            RecommendBasis basis,
                            List<RecommendItem> list) {
}
