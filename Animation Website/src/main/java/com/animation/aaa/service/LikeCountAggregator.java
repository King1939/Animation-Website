package com.animation.aaa.service;

import com.animation.aaa.mapper.UserCommentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 点赞计数合并器：把 800ms 内对同一条评论的 N 次 like_count 变更合并成 1 条 UPDATE。
 * 定位：user_comment.like_count 是真正的热点行（同一条评论的所有点赞都改这一行）；
 *       user_comment_like 的主键是 (username, comment_id)，不同用户写不同行，不冲突，所以保留同步写。
 * 代价：列表里的 like_count 最多滞后 800ms；接口返回时用 pending() 补上未落库的增量，点击者看到的是准数。
 * 方法：
 *   add：累加增量（+1 点赞 / -1 取消）
 *   pending：该评论尚未落库的增量
 *   flush：定时把增量合并后写库，失败放回下轮重试
 */
@Slf4j
@Component
public class LikeCountAggregator {

    /** 合并窗口：800ms 一次，热门评论的 500 次点赞会压成 1 条 UPDATE */
    private static final long FLUSH_MS = 800;

    private final UserCommentMapper mapper;
    private final ConcurrentHashMap<Long, AtomicInteger> pending = new ConcurrentHashMap<>();

    public LikeCountAggregator(UserCommentMapper mapper) {
        this.mapper = mapper;
    }

    public void add(long commentId, int delta) {
        if (delta == 0) {
            return;
        }
        pending.computeIfAbsent(commentId, k -> new AtomicInteger()).addAndGet(delta);
    }

    /** 该评论还有多少增量没落库（接口返回时补上，避免用户看到旧数字） */
    public int pending(long commentId) {
        AtomicInteger box = pending.get(commentId);
        return box == null ? 0 : box.get();
    }

    @Scheduled(fixedDelay = FLUSH_MS)
    public void flush() {
        for (Long commentId : pending.keySet()) {
            AtomicInteger box = pending.remove(commentId);
            if (box == null) {
                continue;
            }
            int delta = box.get();
            if (delta == 0) {
                continue;
            }
            try {
                mapper.addLikeCount(commentId, delta);
            } catch (Exception e) {
                // 写失败放回去和当前值合并，下轮再试，不丢增量
                pending.computeIfAbsent(commentId, k -> new AtomicInteger()).addAndGet(delta);
                log.warn("点赞计数落库失败 commentId={}: {}", commentId, e.getMessage());
            }
        }
    }
}