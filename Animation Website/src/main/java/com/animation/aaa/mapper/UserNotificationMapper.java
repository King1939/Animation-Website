package com.animation.aaa.mapper;

import com.animation.aaa.model.NotificationView;
import lombok.Data;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 用户消息通知 Mapper（user_notification 表）。
 * 每条记录代表“某人的一条评论被回复/被点赞”，未读数按 is_read = 0 统计。
 * 方法：
 *   insert：写入一条通知（reply / like）
 *   countUnread：未读数（走 idx_user_unread 覆盖索引）
 *   selectByUser：消息列表（可按 type 过滤，关联用户昵称头像与番剧名，倒序）
 *   deleteLike：删除某人给某条评论的点赞通知（取消点赞时回滚，保证至多一条）
 *   markOne：把单条消息置为已读（只动自己的消息，防越权）
 *   markAllRead：把该用户全部未读置为已读
 */
@Mapper
public interface UserNotificationMapper {

    /**
     * 写入一条通知，type 为 reply（评论被回复）或 like（评论被点赞）。
     */
    @Insert("INSERT INTO user_notification(username, type, actor, comment_id, subject_id, root_id, content) " +
            "VALUES(#{username}, #{type}, #{actor}, #{commentId}, #{subjectId}, " +
            "#{rootId,jdbcType=BIGINT}, #{content})")
    int insert(@Param("username") String username,
               @Param("type") String type,
               @Param("actor") String actor,
               @Param("commentId") long commentId,
               @Param("subjectId") int subjectId,
               @Param("rootId") Long rootId,
               @Param("content") String content);

    /**
     * 当前用户的未读数（红点数字）。
     */
    @Select("SELECT COUNT(*) FROM user_notification WHERE username = #{username} AND is_read = 0")
    int countUnread(@Param("username") String username);

    /**
     * 当前用户的消息列表，新的在前；type 为 null 时不过滤类型。
     * actorName 昵称优先回退用户名；subjectName 优先中文名；
     * 番剧名两表兼容：详情页既可能读 bgm_subject 也可能读 bgm_anime。
     */
    @Select("SELECT n.id, n.type, n.actor AS actor_username, " +
            "COALESCE(NULLIF(u.nickname, ''), n.actor) AS actor_name, u.avatar AS actor_avatar, " +
            "n.subject_id, " +
            "COALESCE(NULLIF(a.name_cn, ''), a.name, NULLIF(s.name_cn, ''), s.name) AS subject_name, " +
            "n.content, n.is_read AS read_flag, n.create_time " +
            "FROM user_notification n " +
            "LEFT JOIN `user` u ON u.username = n.actor " +
            "LEFT JOIN bgm_anime a ON a.id = n.subject_id " +
            "LEFT JOIN bgm_subject s ON s.id = n.subject_id " +
            "WHERE n.username = #{username} " +
            "AND (#{type,jdbcType=VARCHAR} IS NULL OR n.type = #{type,jdbcType=VARCHAR}) " +
            "ORDER BY n.id DESC LIMIT #{limit}")
    List<NotificationView> selectByUser(@Param("username") String username,
                                        @Param("type") String type,
                                        @Param("limit") int limit);

    /**
     * 删除某人（actor）给某条评论（commentId）的点赞通知，用于取消点赞时回滚；
     * 点赞前也先删一次，避免反复赞/取消产生多条记录。
     */
    @Delete("DELETE FROM user_notification " +
            "WHERE username = #{username} AND type = 'like' " +
            "AND actor = #{actor} AND comment_id = #{commentId}")
    int deleteLike(@Param("username") String username,
                   @Param("actor") String actor,
                   @Param("commentId") long commentId);

    /**
     * 把单条消息置为已读（带 username 条件，只能改自己的消息）。
     * 前端最多一次点一条，逐条更新即可，不用动态 IN。
     */
    @Update("UPDATE user_notification SET is_read = 1 " +
            "WHERE username = #{username} AND id = #{id} AND is_read = 0")
    int markOne(@Param("username") String username, @Param("id") long id);

    /**
     * 全部置为已读。
     */
    @Update("UPDATE user_notification SET is_read = 1 WHERE username = #{username} AND is_read = 0")
    int markAllRead(@Param("username") String username);

    /**
     * 批量写入通知（消费者一次 flush 用一条 SQL 落库，替代 N 次单条 insert）。
     * 逗号分隔的多值 INSERT，单批建议不超过 500 行，避免超过 max_allowed_packet。
     */
    @Insert("<script>" +
            "INSERT INTO user_notification(username, type, actor, comment_id, subject_id, root_id, content) VALUES " +
            "<foreach collection='list' item='it' separator=','>" +
            "(#{it.username}, #{it.type}, #{it.actor}, #{it.commentId}, #{it.subjectId}, " +
            "#{it.rootId,jdbcType=BIGINT}, #{it.content})" +
            "</foreach>" +
            "</script>")
    int insertBatch(@Param("list") List<NotifyRow> rows);

    /**
     * 批量插入用的行对象。
     * 用普通类而不是 record：MyBatis 的属性解析依赖 getter，record 的 username() 形式不保证被识别。
     */
    @Data
    class NotifyRow {
        private String username;
        private String type;
        private String actor;
        private long commentId;
        private int subjectId;
        private Long rootId;
        private String content;
    }
}
