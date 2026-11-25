package com.animation.aaa.task;

import com.animation.aaa.service.AnimeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 全量目录重建
 * 空库时自动补齐
 * 方法：
 *   run：按启动参数或空库判定决定是否触发一次全量目录初始化
 */
@Slf4j
@Component
public class CatalogBootstrapRunner implements ApplicationRunner {

    private final AnimeService animeService;
    /** 启动参数 --anime.catalog.rebuild=true 时为 true：跳过空库判断，强制重跑全量 */
    private final boolean forceRebuild;

    public CatalogBootstrapRunner(AnimeService animeService,
                                  @Value("${anime.catalog.rebuild:false}") boolean forceRebuild) {
        this.animeService = animeService;
        this.forceRebuild = forceRebuild;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (forceRebuild) {
                log.warn("[启动自愈] 收到 --anime.catalog.rebuild=true，强制重跑全量目录");
                animeService.startFullSyncAsync();
                return;
            }
            int local = animeService.catalogCount();
            if (local == 0) {
                // 空库即灾备场景：异步补全，期间目录页为空，跑完后标签关系表一并重建
                log.warn("[启动自愈] bgm_anime 为空，自动触发一次全量目录初始化");
                animeService.startFullSyncAsync();
            } else {
                log.info("bgm_anime 已有 {} 条，跳过全量，交由定时任务做增量", local);
            }
        } catch (Exception e) {
            // 数据库不可用等异常不允许阻断应用启动：目录读接口与定时增量仍可正常工作
            log.error("全量目录判定失败，跳过自动初始化", e);
        }
    }
}
