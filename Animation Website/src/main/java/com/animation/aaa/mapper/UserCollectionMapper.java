package com.animation.aaa.mapper;

import com.animation.aaa.model.UserCollection;
import lombok.Data;
import org.apache.ibatis.annotations.*;

import java.util.List;

/**
 * 用户追番记录 Mapper。
 * 方法：
 *   upsert：添加或更新追番状态
 *   delete：取消追番（删除记录）
 *   findStatus：查询用户对某部番的追番状态
 *   selectPaged：按用户名 + 状态分页查询（关联 bgm_subject 取展示字段）
 *   countByUser：按用户名 + 状态统计总数
 */
@Mapper
public interface UserCollectionMapper {

    /**
     * 添加或更新追番状态（ON DUPLICATE KEY UPDATE status）。
     */
    @Insert("INSERT INTO user_collection(username, subject_id, status) " +
            "VALUES(#{username}, #{subjectId}, #{status}) " +
            "ON DUPLICATE KEY UPDATE status = #{status}, update_time = NOW()")
    int upsert(@Param("username") String username,
               @Param("subjectId") Integer subjectId,
               @Param("status") String status);

    /**
     * 取消追番（删除记录）。
     */
    @Delete("DELETE FROM user_collection WHERE username = #{username} AND subject_id = #{subjectId}")
    int delete(@Param("username") String username, @Param("subjectId") Integer subjectId);

    /**
     * 查询用户对某部番的追番状态（无记录返回 null）。
     */
    @Select("SELECT status FROM user_collection WHERE username = #{username} AND subject_id = #{subjectId}")
    String findStatus(@Param("username") String username, @Param("subjectId") Integer subjectId);

    /**
     * 按用户名+状态分页查询（关联 bgm_subject 获取标题/封面）。
     */
    @Select("SELECT uc.subject_id, uc.status, uc.create_time, " +
            "bs.name, bs.name_cn, bs.cover, bs.rating_score, bs.air_weekday, bs.total_episodes " +
            "FROM user_collection uc " +
            "JOIN bgm_subject bs ON bs.id = uc.subject_id " +
            "WHERE uc.username = #{username} " +
            "AND (#{status} IS NULL OR uc.status = #{status}) " +
            "ORDER BY uc.update_time DESC " +
            "LIMIT #{limit} OFFSET #{offset}")
    List<CollectionRow> selectPaged(@Param("username") String username,
                                    @Param("status") String status,
                                    @Param("offset") int offset,
                                    @Param("limit") int limit);

    /**
     * 按用户名+状态统计总数。
     */
    @Select("SELECT COUNT(*) FROM user_collection WHERE username = #{username} AND (#{status} IS NULL OR status = #{status})")
    int countByUser(@Param("username") String username, @Param("status") String status);

    /**
     * JOIN 查询的行映射。
     */
    @Data
    class CollectionRow {
        private Integer subjectId;
        private String status;
        private java.time.LocalDateTime createTime;
        private String name;
        private String nameCn;
        private String cover;
        private Double ratingScore;
        private Integer airWeekday;
        private Integer totalEpisodes;
    }
}
