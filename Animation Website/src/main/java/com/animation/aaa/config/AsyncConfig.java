package com.animation.aaa.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 异步任务线程池配置：承接 AnimeService.triggerAsync 提交的全部后台补偿任务
 * （详情异步补全、当季列表补偿同步、全量目录初始化）。
 * 方法：
 *   bgmSyncExecutor：创建 Bangumi 抓取/补偿任务专用线程池（IO 密集、低并发）
 */
@Configuration
public class AsyncConfig {

    /**
     * Bangumi 抓取/补偿任务专用池（IO 密集、低并发即可，还要给上游匿名限流留余量）。
     * 拒绝策略用默认的 Abort（抛 RejectedExecutionException），由调用方 triggerAsync
     * 捕获并按任务名记日志——这些任务都是"补损"而非"必执行"，池满丢弃后定时任务会兜底。
     */
    @Bean("bgmSyncExecutor")
    public ThreadPoolTaskExecutor bgmSyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("bgm-sync-");
        // 全量目录初始化等长任务也在此池里跑，优雅停机时给足收尾时间
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        return executor;
    }
}
