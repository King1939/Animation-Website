package com.animation.aaa.task;

import com.animation.aaa.service.AnimeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 番剧数据定时同步任务（数据源：Bangumi api.bgm.tv）。
 * 页面读取只查库，外部 API 的延迟与故障被隔离在同步侧；
 * 同步失败时 AnimeService 内部保留旧库数据，首页不受影响。
 * 方法：
 *   syncSeason：每 30 分钟同步当季番剧列表
 *   syncCatalogNew：每 6 小时检查全量目录增量
 */
@Slf4j
@Component
public class AnimeSyncTask {

    private final AnimeService animeService;

    public AnimeSyncTask(AnimeService animeService) {
        this.animeService = animeService;
    }

    /**
     * 当季列表：启动 5 秒后首次执行（一次 /calendar 请求即全量 upsert，很轻），
     * 之后每 30 分钟一次，刷新评分/在看人数等热度字段。
     */
    @Scheduled(initialDelay = 5_000L, fixedDelay = 30 * 60_000L)
    public void syncSeason() {
        log.info("[定时任务] 开始同步 Bangumi 当季列表...");
        int count = animeService.syncSeason();
        if (count < 0) {
            log.warn("[定时任务] 当季列表同步失败，沿用旧数据");
        }
    }

    /**
     * 全量目录增量（bgm_anime）：判断上游动画总数是否 > 本地已收录，
     * 有新动画则只回拉尾部几页入库（列表按 id 升序，新番落在尾部），绝不重拉全表。
     * 启动 1 分钟后开始，之后每 6 小时一次（增量很轻但无需过频）。
     * 日常维护而已：首次全量由 CatalogBootstrapRunner 在启动阶段自动补齐（空库自愈）；
     * 未初始化时 AnimeService 内部会跳过并提示。
     */
    @Scheduled(initialDelay = 60_000L, fixedDelay = 6 * 3600_000L)
    public void syncCatalogNew() {
        log.info("[定时任务] 检查 Bangumi 全量目录是否有新动画...");
        int added = animeService.syncCatalogNew();
        if (added > 0) {
            log.info("[定时任务] Bangumi 全量目录增量新增 {} 条", added);
        } else if (added < 0) {
            log.warn("[定时任务] 全量目录增量跳过（bgm_anime 尚未初始化或上游不可达）");
        }
    }
}
