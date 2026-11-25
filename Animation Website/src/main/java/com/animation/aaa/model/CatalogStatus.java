package com.animation.aaa.model;

/**
 * Bangumi 全量目录（bgm_anime）同步状态快照，供触发一次性全量后轮询进度。
 *
 * @param running         是否正在同步（全量或增量）
 * @param upstreamTotal   上游动画总数（最近一次读取；-1 = 尚未开始/未取到）
 * @param processed       本轮全量已处理条数
 * @param localCount      本地 bgm_anime 已收录条数
 * @param localMaxId      本地最大 subject id（列表按 id 升序，新番 id 更大）
 */
public record CatalogStatus(boolean running,
                            int upstreamTotal,
                            long processed,
                            int localCount,
                            int localMaxId) {
}
