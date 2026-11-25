package com.animation.aaa.mapper;

import com.animation.aaa.model.MessageView;
import com.animation.aaa.model.UserMessage;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 私信消息 Mapper（user_message 表）。
 * 方法：
 *   insert：写入一条消息（返回自增 id）
 *   selectById：按 id 回查（取数据库生成的发送时间）
 *   selectHistory：某会话最近的消息（倒序，展示层再反转）
 *   markRead：进入会话时把该会话里我收到的消息置为已读
 *   countUnread：我的私信未读总数（铃铛红点用）
 */
@Mapper
public interface UserMessageMapper {

    @Insert("INSERT INTO user_message(conversation_id, sender, receiver, content) " +
            "VALUES(#{conversationId}, #{sender}, #{receiver}, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(UserMessage message);

    @Select("SELECT id, conversation_id, sender, receiver, content, create_time " +
            "FROM user_message WHERE id = #{id}")
    UserMessage selectById(@Param("id") long id);

    /**
     * 会话最近 limit 条消息（倒序取，保证只取最新的），mine 表示是我发的。
     */
    @Select("SELECT id, sender, content, create_time, (sender = #{me}) AS mine " +
            "FROM user_message WHERE conversation_id = #{conversationId} " +
            "ORDER BY id DESC LIMIT #{limit}")
    List<MessageView> selectHistory(@Param("conversationId") long conversationId,
                                    @Param("me") String me,
                                    @Param("limit") int limit);

    /**
     * 进入会话即已读：只标记我收到的消息。
     */
    @Update("UPDATE user_message SET is_read = 1 " +
            "WHERE conversation_id = #{conversationId} AND receiver = #{me} AND is_read = 0")
    int markRead(@Param("conversationId") long conversationId, @Param("me") String me);

    /**
     * 我的私信未读总数（含所有会话），用于铃铛红点。
     */
    @Select("SELECT COUNT(*) FROM user_message WHERE receiver = #{me} AND is_read = 0")
    int countUnread(@Param("me") String me);
}
