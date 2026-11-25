package com.animation.aaa.mapper;

import com.animation.aaa.model.ConversationView;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 私信会话 Mapper（user_conversation 表）。
 * user_a / user_b 按字典序存放（a &lt; b），配合 uk_pair 保证两人只有一个会话。
 * 方法：
 *   insertIgnore：建会话（已存在则忽略）
 *   selectIdByPair：按规范化后的两人查会话 id
 *   updateLast：发送消息后刷新最新消息摘要与时间
 *   selectByUser：我的会话列表（对方昵称头像 + 最新消息 + 该会话未读数）
 */
@Mapper
public interface UserConversationMapper {

    /**
     * 建会话；唯一键冲突时忽略，调用方再查一次 id。
     */
    @Insert("INSERT IGNORE INTO user_conversation(user_a, user_b) VALUES(#{userA}, #{userB})")
    int insertIgnore(@Param("userA") String userA, @Param("userB") String userB);

    /**
     * 按（字典序较小者, 较大者）查会话 id，无则 null。
     */
    @Select("SELECT id FROM user_conversation WHERE user_a = #{userA} AND user_b = #{userB}")
    Long selectIdByPair(@Param("userA") String userA, @Param("userB") String userB);

    /**
     * 刷新会话的最新消息摘要、发送人与时间（列表按 last_time 倒序）。
     */
    @Update("UPDATE user_conversation SET last_message = #{lastMessage}, last_sender = #{lastSender}, " +
            "last_time = NOW() WHERE id = #{id}")
    int updateLast(@Param("id") long id,
                   @Param("lastMessage") String lastMessage,
                   @Param("lastSender") String lastSender);

    /**
     * 我的会话列表：peer 为对方；peerName 昵称优先回退用户名；unread 为我在该会话的未读数。
     * 最新消息与未读都走索引，不聚合消息表。
     */
    @Select("SELECT " +
            "CASE WHEN c.user_a = #{me} THEN c.user_b ELSE c.user_a END AS peer, " +
            "COALESCE(NULLIF(u.nickname, ''), " +
            "         CASE WHEN c.user_a = #{me} THEN c.user_b ELSE c.user_a END) AS peer_name, " +
            "u.avatar AS peer_avatar, " +
            "c.last_message, c.last_sender, c.last_time, " +
            "(SELECT COUNT(*) FROM user_message m " +
            " WHERE m.conversation_id = c.id AND m.receiver = #{me} AND m.is_read = 0) AS unread " +
            "FROM user_conversation c " +
            "LEFT JOIN `user` u ON u.username = " +
            "     (CASE WHEN c.user_a = #{me} THEN c.user_b ELSE c.user_a END) " +
            "WHERE c.user_a = #{me} OR c.user_b = #{me} " +
            "ORDER BY c.last_time DESC LIMIT #{limit}")
    List<ConversationView> selectByUser(@Param("me") String me, @Param("limit") int limit);

    /**
     * 记录私信副作用处理失败的毒丸事件（隔离表）。
     */
    @Insert("INSERT INTO dm_side_effect_fail(event_id, conversation_id, sender, receiver, content, error_msg) " +
            "VALUES(#{eventId}, #{conversationId}, #{sender}, #{receiver}, #{content}, #{errorMsg})")
    int insertFailLog(@Param("eventId") String eventId,
                      @Param("conversationId") long conversationId,
                      @Param("sender") String sender,
                      @Param("receiver") String receiver,
                      @Param("content") String content,
                      @Param("errorMsg") String errorMsg);
}
