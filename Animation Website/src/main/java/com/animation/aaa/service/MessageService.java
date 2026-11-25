package com.animation.aaa.service;

import com.animation.aaa.config.MqConfig;
import com.animation.aaa.mapper.UserConversationMapper;
import com.animation.aaa.mapper.UserMapper;
import com.animation.aaa.mapper.UserMessageMapper;
import com.animation.aaa.model.ConversationView;
import com.animation.aaa.model.MessageView;
import com.animation.aaa.model.User;
import com.animation.aaa.model.UserBrief;
import com.animation.aaa.model.UserMessage;
import com.animation.aaa.mq.MqPublisher;
import com.animation.aaa.mq.event.DmSentEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 私信业务：会话列表、聊天记录、发送消息、进入会话已读。
 * 两人只有一个会话（user_conversation 用字典序规范化 + 唯一键保证），消息落 user_message。
 * 方法：
 *   conversations：我的会话列表（对方昵称头像 + 最新消息 + 该会话未读数）
 *   peerProfile：聊天页头部用的对方资料（昵称/头像）
 *   history：与某人的最近聊天记录（时间正序，mine 标记是否我发的）
 *   send：发送私信（建/找会话 → 落消息 → 刷新会话摘要 → 推送对方未读数）
 *   markRead：进入会话即把收到的消息置已读，返回我的私信未读总数
 *   unreadCount：我的私信未读总数（铃铛红点）
 */
@Slf4j
@Service
public class MessageService {

    /** 单条消息最大长度（与表字段一致） */
    private static final int MAX_CONTENT = 1000;
    /** 单次拉取的聊天记录上限 */
    private static final int MAX_HISTORY = 100;
    /** 会话列表上限 */
    private static final int MAX_CONVERSATIONS = 50;
    /** 会话列表展示的最新消息摘要长度 */
    private static final int SUMMARY_LEN = 60;

    private final UserConversationMapper convMapper;
    private final UserMessageMapper msgMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final MqPublisher publisher;

    public MessageService(UserConversationMapper convMapper, UserMessageMapper msgMapper,
                          UserMapper userMapper, NotificationService notificationService,
                          MqPublisher publisher) {
        this.convMapper = convMapper;
        this.msgMapper = msgMapper;
        this.userMapper = userMapper;
        this.notificationService = notificationService;
        this.publisher = publisher;
    }

    /** 我的会话列表（最近有消息的在前） */
    public List<ConversationView> conversations(String me) {
        return convMapper.selectByUser(me, MAX_CONVERSATIONS);
    }

    /**
     * 对方简要资料：聊天页头部展示头像与姓名，昵称未设置时回退用户名。
     */
    public UserBrief peerProfile(String peer) {
        if (peer == null || peer.isBlank()) {
            throw new IllegalArgumentException("请选择聊天对象");
        }
        User user = userMapper.findByUsername(peer.trim());
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        UserBrief brief = new UserBrief();
        brief.setUsername(user.getUsername());
        brief.setNickname(user.getNickname() == null || user.getNickname().isBlank()
                ? user.getUsername() : user.getNickname());
        brief.setAvatar(user.getAvatar());
        return brief;
    }

    /** 与某人的最近聊天记录：倒序取最新 limit 条后反转成时间正序；没有会话时返回空列表 */
    public List<MessageView> history(String me, String peer, int limit) {
        Long convId = conversationIdOf(me, peer);
        if (convId == null) {
            return Collections.emptyList();
        }
        int n = Math.min(Math.max(1, limit), MAX_HISTORY);
        List<MessageView> list = msgMapper.selectHistory(convId, me, n);
        Collections.reverse(list);
        return list;
    }

    /**
     * 发送私信：校验 + 找/建会话 + 落消息（这三步必须同步，用户要拿到消息 id 和「已发送」状态），
     * 会话摘要、对方未读数、实时推送在提交后投递到 MQ；MQ 不可用时同步兜底。
     */
    @Transactional
    public MessageView send(String from, String to, String content) {
        if (to == null || to.isBlank()) {
            throw new IllegalArgumentException("请选择收信人");
        }
        String peer = to.trim();
        if (peer.equals(from)) {
            throw new IllegalArgumentException("不能给自己发私信");
        }
        if (userMapper.findByUsername(peer) == null) {
            throw new IllegalArgumentException("收信人不存在");
        }
        String text = normalize(content);
        long convId = ensureConversation(from, peer);

        UserMessage m = new UserMessage();
        m.setConversationId(convId);
        m.setSender(from);
        m.setReceiver(peer);
        m.setContent(text);
        msgMapper.insert(m);

        LocalDateTime now = LocalDateTime.now().withNano(0);
        String brief = summary(text);
        DmSentEvent event = new DmSentEvent(UUID.randomUUID().toString(), convId, from, peer,
                brief, m.getId(), text, now);
        afterCommit(() -> {
            if (publisher.publish(MqConfig.RK_DM, event)) {
                return;
            }
            // MQ 不可用：同步补上摘要与未读数，保证功能不降级
            try {
                convMapper.updateLast(convId, brief, from);
                notificationService.onDmSent(peer);
            } catch (Exception e) {
                log.warn("私信副作用降级失败 convId={}: {}", convId, e.getMessage());
            }
        });

        MessageView view = new MessageView();
        view.setId(m.getId());
        view.setSender(from);
        view.setContent(text);
        view.setCreateTime(now);
        view.setMine(true);
        return view;
    }
    /**
     * 事务提交后再执行；无事务时立即执行。afterCommit 抛异常会冒到调用方，必须整体 try/catch。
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

    /**
     * 进入会话即已读：只标记我收到的消息，返回我的私信未读总数。
     */
    @Transactional
    public int markRead(String me, String peer) {
        Long convId = conversationIdOf(me, peer);
        if (convId != null) {
            msgMapper.markRead(convId, me);
        }
        notificationService.onDmRead(me);
        return msgMapper.countUnread(me);
    }

    /** 我的私信未读总数 */
    public int unreadCount(String me) {
        return msgMapper.countUnread(me);
    }

    /** 找会话 id；没有会话返回 null */
    private Long conversationIdOf(String me, String peer) {
        if (peer == null || peer.isBlank() || peer.equals(me)) {
            return null;
        }
        String[] pair = pairOf(me, peer.trim());
        return convMapper.selectIdByPair(pair[0], pair[1]);
    }

    /** 找/建会话：INSERT IGNORE 处理并发首次发信，再查一次 id */
    private long ensureConversation(String from, String to) {
        String[] pair = pairOf(from, to);
        Long id = convMapper.selectIdByPair(pair[0], pair[1]);
        if (id == null) {
            convMapper.insertIgnore(pair[0], pair[1]);
            id = convMapper.selectIdByPair(pair[0], pair[1]);
        }
        if (id == null) {
            throw new IllegalStateException("会话创建失败，请稍后重试");
        }
        return id;
    }

    /** 两人按字典序规范化，保证 (a, b) 唯一 */
    private static String[] pairOf(String x, String y) {
        return x.compareTo(y) < 0 ? new String[]{x, y} : new String[]{y, x};
    }

    /** 消息校验与去空白 */
    private static String normalize(String content) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("消息内容不能为空");
        }
        if (text.length() > MAX_CONTENT) {
            throw new IllegalArgumentException("消息最多 " + MAX_CONTENT + " 字");
        }
        return text;
    }

    /** 会话列表摘要：截断到 60 字，完整内容在会话里看 */
    private static String summary(String text) {
        return text.length() > SUMMARY_LEN ? text.substring(0, SUMMARY_LEN) + "…" : text;
    }
}
