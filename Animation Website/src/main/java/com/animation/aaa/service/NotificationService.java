package com.animation.aaa.service;
/**
 * 方法：
 *      notifyReplu：写一条回复通知
 *      notifyLike / removeLike：点赞或点赞被取消时增删通知
 *      onDmSet / onDmRead：私信写入、已读后调整未读私信数
 *      unreadCount：未读数
 *      list：消息列表
 *      markRead / markAllRead：已读，返回操作后的未读数
 */

import com.animation.aaa.mapper.UserNotificationMapper;
import com.animation.aaa.model.NotificationView;
import com.animation.aaa.mq.event.NotifyEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Slf4j
@Service
public class NotificationService {
    //通知类型：评论回复
    public static final String TYPE_REPLY = "reply";
    //通知类型：评论被点赞
    public static final String TYPE_LIKE = "like";
    //消息列表单次返回最多条数
    public static final int MAX_LIST = 30;
    //消息摘要长度
    public static final int SUMMARY_LEN = 60;

    private final UserNotificationMapper mapper;
    private final UnreadCounter unreadCounter;
    private final NotifyPushService pushService;

    public NotificationService(UserNotificationMapper mapper, UnreadCounter unreadCounter,
                               NotifyPushService pushService) {
        this.mapper = mapper;
        this.unreadCounter = unreadCounter;
        this.pushService = pushService;
    }

    /* ================ 写入 ====================*/
    //写一条回复通知，自己回复自己时跳过
    public void notifyReply(String recipient, String actor, long commentId,
                            int subjectId, Long rootId, String content) {
        if (skip(recipient, actor)) {
            return;
        }
        mapper.insert(recipient, TYPE_REPLY, actor, commentId, subjectId, rootId, summary(content));
        unreadCounter.incrNotify(recipient, 1);
        pushService.request(recipient);
    }

    //写一条点赞通知
    public void notifyLike(String recipient, String actor, long commentId,
                           int subjectId, Long rootId, String content) {
        if (skip(recipient, actor)) {
            return;
        }
        int deleted = Math.min(mapper.deleteLike(recipient, actor, commentId), 1);
        mapper.insert(recipient, TYPE_LIKE, actor, commentId, subjectId, rootId, summary(content));
        int delta = 1 - deleted;
        if (delta != 0) {
            unreadCounter.incrNotify(recipient, delta);
            pushService.request(recipient);
        }
    }

    //取消点赞时删除对应的点赞通知
    public void removeLike(String recipient, String actor, long commentId) {
        if (skip(recipient, actor)) {
            return;
        }
        int deleted = Math.min(mapper.deleteLike(recipient, actor, commentId), 1);
        if (deleted > 0) {
            unreadCounter.incrNotify(recipient, -deleted);
            pushService.request(recipient);
        }
    }

    //私信落库后调用：未读私信 +1 并刷新红点
    public void onDmSent(String receiver) {
        unreadCounter.incrDm(receiver, 1);
        pushService.request(receiver);
    }

    //私信已读后调用：dm覆盖成DB的真实剩余数
    public void onDmRead(String username) {
        unreadCounter.refreshDm(username);
    }

    private static boolean skip(String recipient, String actor) {
        return recipient == null || recipient.isBlank() || recipient.equals(actor);
    }

    //通知截断：避免长评论
    private static String summary(String content) {
        String text = content == null ? "" : content.trim();
        return text.length() > SUMMARY_LEN ? text.substring(0, SUMMARY_LEN) + "…" : text;
    }

    /*=========== 查询与已读 ======================*/
    //未读数
    public int unreadCount(String username) {
        return unreadCounter.total(username);
    }

    //消息列表
    public List<NotificationView> list(String username, String type, int limit) {
        int n = Math.min(Math.max(1, limit), MAX_LIST);
        String t = (type == null || type.isBlank()) ? null : type;
        return mapper.selectByUser(username, t, n);
    }

    //指定的消息置为已读
    public int markRead(String username, List<Long> ids) {
        if (ids != null) {
            for (Long id : ids) {
                if (id != null) {
                    mapper.markOne(username, id);
                }
            }
        }
        return unreadCounter.refresh(username);
    }

    //全部置为已读
    public int markAllRead(String username) {
        mapper.markAllRead(username);
        return unreadCounter.refresh(username);
    }

    //批量落库通知事件
    @Transactional
    public void applyBatch(List<NotifyEvent> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        List<UserNotificationMapper.NotifyRow> rows = new ArrayList<>();
        //保留插入顺序
        Map<String, NotifyEvent> collapsed = new LinkedHashMap<>();
        //每个接收者的未读数净变化
        Map<String, Integer> delta = new HashMap<>();

        for (NotifyEvent e : events) {
            if (skip(e.recipient(), e.actor())) {
                continue;
            }
            if (NotifyEvent.REPLY.equals(e.action())) {
                rows.add(row(e, TYPE_REPLY));
                delta.merge(e.recipient(), 1, Integer::sum);
            } else {
                collapsed.put(e.recipient() + "|" + e.actor() + "|" + e.commentId(), e);
            }
        }

        for (NotifyEvent e : collapsed.values()) {
            int deleted = Math.min(mapper.deleteLike(e.recipient(), e.actor(), e.commentId()), 1);
            if (NotifyEvent.LIKE.equals(e.action())) {
                rows.add(row(e, TYPE_LIKE));
                int d = 1 - deleted;
                if (d != 0) {
                    delta.merge(e.recipient(), d, Integer::sum);
                }
            } else if (deleted > 0) {
                delta.merge(e.recipient(), -deleted, Integer::sum);
            }
        }
        if (!rows.isEmpty()) {
            mapper.insertBatch(rows);
        }
        delta.forEach((username, d) -> {
            if (d != 0) {
                unreadCounter.incrNotify(username, d);
                pushService.request(username);
            }
        });
    }
    private static UserNotificationMapper.NotifyRow row(NotifyEvent e, String type) {
        UserNotificationMapper.NotifyRow r = new UserNotificationMapper.NotifyRow();
        r.setUsername(e.recipient());
        r.setType(type);
        r.setActor(e.actor());
        r.setCommentId(e.commentId());
        r.setSubjectId(e.subjectId());
        r.setRootId(e.rootId());
        r.setContent(summary(e.content()));
        return r;
    }
    /** 私信批量落库后调用：一次性加上本批的增量（消费者用） */
    public void incrDmBy(String receiver, int delta) {
        if (delta == 0) {
            return;
        }
        unreadCounter.incrDm(receiver, delta);
        pushService.request(receiver);
    }
}