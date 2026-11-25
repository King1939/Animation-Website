package com.animation.aaa.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 评论点赞明细 Mapper：(username, comment_id) 联合主键，一人一条评论只赞一次。
 * 方法：
 *   insertIgnore：点赞（重复点赞不报错，返回 0 表示本来就赞过）
 *   delete：取消点赞（返回 0 表示本来就没赞）
 */
@Mapper
public interface UserCommentLikeMapper {

    /**
     * 点赞：已在明细表里则忽略（INSERT IGNORE），返回受影响行数用于区分"新增点赞"与"已赞"。
     */
    @Insert("INSERT IGNORE INTO user_comment_like(comment_id, username) " +
            "VALUES(#{commentId}, #{username})")
    int insertIgnore(@Param("commentId") long commentId, @Param("username") String username);

    /**
     * 取消点赞：删除明细行，返回受影响行数用于判断是否真的取消过。
     */
    @Delete("DELETE FROM user_comment_like WHERE comment_id = #{commentId} AND username = #{username}")
    int delete(@Param("commentId") long commentId, @Param("username") String username);
}
