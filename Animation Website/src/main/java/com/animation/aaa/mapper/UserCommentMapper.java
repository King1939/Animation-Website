package com.animation.aaa.mapper;

import com.animation.aaa.model.CommentView;
import com.animation.aaa.model.UserComment;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 用户番剧评论 Mapper。
 * 主评论（parent_id IS NULL）与回复（root_id 指向主评论、parent_id 指向被回复评论）同表存储。
 * 方法：
 *   insert：新增评论（主评论或回复）
 *   selectMainByUser：查询用户对某部番的主评论
 *   updateMain：修改主评论（覆盖评分与内容并刷新时间）
 *   selectById：按 id 查评论（回复定位/校验）
 *   selectAllBySubject：某部番的全部评论（全量、时间正序，含点赞数与当前用户是否已赞）
 *   selectMainViewByUser：用户主评论的展示视图（弹窗回填）
 *   addLikeCount：点赞数 +1/-1（GREATEST 保证不为负）
 *   selectLikeCount：查评论当前点赞数
 */
@Mapper
public interface UserCommentMapper {

    /**
     * 新增评论（主评论或回复）。root_id/parent_id/score 允许为 null。
     */
    @Insert("INSERT INTO user_comment(username, subject_id, root_id, parent_id, score, content) " +
            "VALUES(#{username}, #{subjectId}, #{rootId,jdbcType=BIGINT}, " +
            "#{parentId,jdbcType=BIGINT}, #{score,jdbcType=DECIMAL}, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(UserComment comment);

    /**
     * 当前用户对某部番的主评论（一人一条，无则 null）。
     */
    @Select("SELECT id, username, subject_id, root_id, parent_id, score, content, create_time " +
            "FROM user_comment " +
            "WHERE subject_id = #{subjectId} AND username = #{username} AND parent_id IS NULL " +
            "LIMIT 1")
    UserComment selectMainByUser(@Param("username") String username, @Param("subjectId") int subjectId);

    /**
     * 修改主评论：覆盖评分与内容，并把发表时间刷新为当前时间。
     */
    @Update("UPDATE user_comment SET score = #{score}, content = #{content}, create_time = NOW() " +
            "WHERE id = #{id}")
    int updateMain(@Param("id") long id, @Param("score") double score, @Param("content") String content);

    /**
     * 按 id 查评论（回复时用于确定 root_id 与校验存在性）。
     */
    @Select("SELECT id, username, subject_id, root_id, parent_id, score, content, create_time " +
            "FROM user_comment WHERE id = #{id}")
    UserComment selectById(@Param("id") long id);

    /**
     * 某部番的全部评论（主评论 + 回复），全量返回，按时间正序；前端按 rootId/parentId 组装楼层。
     * nickname 昵称优先回退用户名；replyToName 为被直接回复者的显示名；
     * liked 表示当前登录用户是否已给该评论点过赞（明细表 EXISTS 子查询）。
     */
    @Select("SELECT c.id, c.username, " +
            "COALESCE(NULLIF(u.nickname, ''), c.username) AS nickname, " +
            "c.subject_id, c.root_id, c.parent_id, c.score, c.content, c.create_time, c.like_count, " +
            "EXISTS(SELECT 1 FROM user_comment_like l " +
            "       WHERE l.comment_id = c.id AND l.username = #{username}) AS liked, " +
            "(SELECT COALESCE(NULLIF(u2.nickname, ''), c2.username) " +
            " FROM user_comment c2 LEFT JOIN `user` u2 ON u2.username = c2.username " +
            " WHERE c2.id = c.parent_id) AS reply_to_name " +
            "FROM user_comment c LEFT JOIN `user` u ON u.username = c.username " +
            "WHERE c.subject_id = #{subjectId} " +
            "ORDER BY c.create_time ASC, c.id ASC")
    List<CommentView> selectAllBySubject(@Param("subjectId") int subjectId,
                                        @Param("username") String username);

    /**
     * 当前用户对某部番的主评论（弹窗回填用，无则 null）。
     */
    @Select("SELECT c.id, c.username, " +
            "COALESCE(NULLIF(u.nickname, ''), c.username) AS nickname, " +
            "c.subject_id, c.root_id, c.parent_id, c.score, c.content, c.create_time, " +
            "NULL AS reply_to_name " +
            "FROM user_comment c LEFT JOIN `user` u ON u.username = c.username " +
            "WHERE c.subject_id = #{subjectId} AND c.username = #{username} AND c.parent_id IS NULL " +
            "LIMIT 1")
    CommentView selectMainViewByUser(@Param("username") String username, @Param("subjectId") int subjectId);

    /**
     * 点赞数增减：delta 为 1（点赞）或 -1（取消）。GREATEST 保证并发下不会出现负数。
     */
    @Update("UPDATE user_comment SET like_count = GREATEST(like_count + #{delta}, 0) WHERE id = #{id}")
    int addLikeCount(@Param("id") long id, @Param("delta") int delta);

    /**
     * 查询评论当前点赞数（点赞/取消后返回给前端做权威值）。
     */
    @Select("SELECT like_count FROM user_comment WHERE id = #{id}")
    Integer selectLikeCount(@Param("id") long id);
}
