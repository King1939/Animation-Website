package com.animation.aaa.service;

import com.animation.aaa.config.MqConfig;
import com.animation.aaa.model.CommentLikeState;
import com.animation.aaa.model.CommentView;
import com.animation.aaa.model.UserComment;
import com.animation.aaa.mapper.UserCommentLikeMapper;
import com.animation.aaa.mapper.UserCommentMapper;
import com.animation.aaa.mq.MqPublisher;
import com.animation.aaa.mq.event.NotifyEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;

/**
 * 番剧评论业务：主评论发表/更新、楼中楼回复与列表查询。
 * 方法：
 *   save：发表或更新主评论（0.5-5 星，半星步进）
 *   reply：回复某条评论（rootId 指向主评论，parentId 指向被回复评论），并给被回复者/楼主发通知
 *   list：某部番的全部评论（主评论 + 回复，全量、时间正序，含当前用户的点赞状态）
 *   mine：当前用户对某部番的主评论
 *   toggleLike：点赞/取消点赞（幂等切换，返回最新点赞数与点赞状态，并给作者发点赞通知）
 */
@Slf4j
@Service
public class UserCommentService {

    /** 评论最大长度（与表字段一致） */
    private static final int MAX_CONTENT = 1000;

    private final UserCommentMapper mapper;
    private final UserCommentLikeMapper likeMapper;
    private final NotificationService notificationService;
    private final MqPublisher publisher;
    private final LikeCountAggregator likeCountAggregator;

    public UserCommentService(UserCommentMapper mapper, UserCommentLikeMapper likeMapper,
                              NotificationService notificationService,
                              MqPublisher publisher,
                              LikeCountAggregator likeCountAggregator) {
        this.mapper = mapper;
        this.likeMapper = likeMapper;
        this.notificationService = notificationService;
        this.publisher = publisher;
        this.likeCountAggregator = likeCountAggregator;
    }

    /**
     * 发表或更新主评论：评分 0.5-5 星（支持半星）、内容非空且不超过 1000 字。
     * 同一用户对同一部番只保留一条主评论，重复提交会覆盖旧内容并刷新发表时间。
     */
    public void save(String username, Integer subjectId, Double score, String content) {
        if (subjectId == null || subjectId <= 0) {
            throw new IllegalArgumentException("番剧 ID 不合法");
        }
        if (!isValidStar(score)) {
            throw new IllegalArgumentException("请选择 0.5-5 星评分（支持半星）");
        }
        String text = normalizeContent(content);
        UserComment existing = mapper.selectMainByUser(username, subjectId);
        if (existing != null) {
            mapper.updateMain(existing.getId(), score, text);
        } else {
            UserComment c = new UserComment();
            c.setUsername(username);
            c.setSubjectId(subjectId);
            c.setScore(score);
            c.setContent(text);
            mapper.insert(c);
        }
    }

    /**
     * 回复某条评论（回复本身也可以再被回复）。
     * root_id 统一指向所属主评论，parent_id 指向被直接回复的评论。
     * 回复与通知事件在同一事务内完成：事件在提交后发布，回滚则事件不会发出。
     */
    @Transactional
    public void reply(String username, Integer subjectId, Long parentId, String content) {
        if (subjectId == null || subjectId <= 0) {
            throw new IllegalArgumentException("番剧 ID 不合法");
        }
        if (parentId == null) {
            throw new IllegalArgumentException("请指定要回复的评论");
        }
        String text = normalizeContent(content);
        UserComment parent = mapper.selectById(parentId);
        if (parent == null || !subjectId.equals(parent.getSubjectId())) {
            throw new IllegalArgumentException("被回复的评论不存在");
        }
        UserComment c = new UserComment();
        c.setUsername(username);
        c.setSubjectId(subjectId);
        // 主评论本身 rootId 为 null → 回复归到它；回复再被回复 → 沿用其 rootId
        c.setRootId(parent.getRootId() == null ? parent.getId() : parent.getRootId());
        c.setParentId(parentId);
        c.setContent(text);
        mapper.insert(c);
        // 回复已落库，通知失败不影响回复本身
        pushReplyNotifications(username, subjectId, parent, c);
    }

    /**
     * 回复通知：被直接回复者 + 楼主（主评论作者）都提醒；
     * 两者为同一人时只发一条，自己回复自己不提醒（NotificationService 内已做判断）。
     */
    private void pushReplyNotifications(String actor, Integer subjectId, UserComment parent, UserComment reply) {
        String text = reply.getContent();
        Long rootId = reply.getRootId();
        afterCommit(() -> {
            publishOrFallback(replyEvent(parent.getUsername(), actor, reply.getId(), subjectId, rootId, text));
            if (rootId != null) {
                UserComment root = mapper.selectById(rootId);
                if (root != null && !root.getUsername().equals(parent.getUsername())) {
                    publishOrFallback(replyEvent(root.getUsername(), actor, reply.getId(), subjectId, rootId, text));
                }
            }
        });
    }

    private static NotifyEvent replyEvent(String recipient, String actor, long commentId,
                                          int subjectId, Long rootId, String content) {
        return new NotifyEvent(UUID.randomUUID().toString(), NotifyEvent.REPLY, recipient, actor,
                commentId, subjectId, rootId, content);
    }

    /** 某部番的全部评论（主评论 + 回复，全量、时间正序，前端组装楼层） */
    public List<CommentView> list(int subjectId, String username) {
        return mapper.selectAllBySubject(subjectId, username);
    }

    /**
     * 点赞/取消点赞（同一接口幂等切换）：
     * 未赞 → 插入明细并 like_count +1；已赞 → 删除明细并 like_count -1。
     * 用 INSERT IGNORE 的受影响行数区分分支，重复请求不会把计数扣成负数。
     * 点赞通知走 MQ（同一批内按用户折叠），通知失败不影响点赞本身。
     */
    @Transactional
    public CommentLikeState toggleLike(String username, Long commentId) {
        if (commentId == null || commentId <= 0) {
            throw new IllegalArgumentException("评论 ID 不合法");
        }
        UserComment target = mapper.selectById(commentId);
        if (target == null) {
            throw new IllegalArgumentException("评论不存在");
        }
        boolean liked;
        if (likeMapper.insertIgnore(commentId, username) > 0) {
            // 计数合并：不直接 UPDATE，交给 LikeCountAggregator 每 800ms 合并一次
            likeCountAggregator.add(commentId, 1);
            liked = true;
        } else {
            // 明细已存在 → 本次点击视为取消；只有真删掉了才减计数
            if (likeMapper.delete(commentId, username) > 0) {
                likeCountAggregator.add(commentId, -1);
            }
            liked = false;
        }
        NotifyEvent event = new NotifyEvent(UUID.randomUUID().toString(),
                liked ? NotifyEvent.LIKE : NotifyEvent.UNLIKE,
                target.getUsername(), username, commentId, target.getSubjectId(),
                target.getRootId(), target.getContent());
        afterCommit(() -> publishOrFallback(event));
        Integer db = mapper.selectLikeCount(commentId);
        int count = Math.max(0, (db == null ? 0 : db) + likeCountAggregator.pending(commentId));
        return new CommentLikeState(count, liked);
    }
    /**
     * 发布通知事件；MQ 不可用时立刻同步写，保证红点不丢。
     */
    private void publishOrFallback(NotifyEvent e) {
        if (publisher.publish(MqConfig.RK_NOTIFY, e)) {
            return;
        }
        try {
            if (NotifyEvent.LIKE.equals(e.action())) {
                notificationService.notifyLike(e.recipient(), e.actor(), e.commentId(),
                        e.subjectId(), e.rootId(), e.content());
            } else if (NotifyEvent.UNLIKE.equals(e.action())) {
                notificationService.removeLike(e.recipient(), e.actor(), e.commentId());
            } else {
                notificationService.notifyReply(e.recipient(), e.actor(), e.commentId(),
                        e.subjectId(), e.rootId(), e.content());
            }
        } catch (Exception ex) {
            log.warn("通知降级写失败 commentId={}: {}", e.commentId(), ex.getMessage());
        }
    }
    /**
     * 事务提交后再执行；无事务时立即执行。
     * afterCommit 里抛异常会冒到调用方（此时 DB 已提交），所以必须整体 try/catch。
     */
    private static void afterCommit(Runnable task) {
        Runnable safe = () -> {
            try {
                task.run();
            } catch (Exception e) {
                log.warn("提交后任务执行失败: {}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }

    /** 当前用户对某部番的主评论（无则 null） */
    public CommentView mine(String username, int subjectId) {
        return mapper.selectMainViewByUser(username, subjectId);
    }

    /** 评分合法：0.5-5.0 且为 0.5 的整数倍 */
    private static boolean isValidStar(Double score) {
        if (score == null || score < 0.5 || score > 5) {
            return false;
        }
        double doubled = score * 2;
        return Math.abs(doubled - Math.rint(doubled)) < 1e-9;
    }

    /** 内容校验与去空白 */
    private static String normalizeContent(String content) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("评论内容不能为空");
        }
        if (text.length() > MAX_CONTENT) {
            throw new IllegalArgumentException("评论最多 " + MAX_CONTENT + " 字");
        }
        return text;
    }
}
