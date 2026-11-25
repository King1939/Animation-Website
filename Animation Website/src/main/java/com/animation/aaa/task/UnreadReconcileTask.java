package com.animation.aaa.task;

import com.animation.aaa.service.NotifyPushService;
import com.animation.aaa.service.UnreadCounter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 未读数对账：每 10 分钟把在线用户的 Redis 计数重算一次，修正 Redis 抖动/故障期间产生的漂移。
 */
@Slf4j
@Component
public class UnreadReconcileTask {
    private final NotifyPushService pushService;
    private final UnreadCounter unreadCounter;

    public UnreadReconcileTask(NotifyPushService pushService, UnreadCounter unreadCounter) {
        this.pushService = pushService;
        this.unreadCounter = unreadCounter;
    }

    //首次延迟五分钟，之后每十分钟一次
    @Scheduled(initialDelay = 5 * 60000L,fixedDelay = 10 * 60000L)
    public void reconcile(){
        int fixed = 0;
        for(String username : pushService.onlineUsers()){
            try{
                unreadCounter.refresh(username);
                fixed++;
            } catch (Exception e){
                log.warn("未读数对账失败 user={}: {}", username, e.getMessage());
            }
        }
        if(fixed > 0){
            log.debug("未读数对账完成，在线用户 {} 个", fixed);
        }
    }
}
