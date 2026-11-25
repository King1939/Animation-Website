package com.animation.aaa.mapper;

import lombok.Data;
import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 播放记录 Mapper：一人一部番一条（uk_user_subject），重复上报即覆盖进度。
 * 方法：
 *   upsert：写入/更新续播记录（集号或进度变化都走这里）
 *   selectOne：查询某部番的续播记录（观看页进入时读进度）
 *   selectPaged：按用户分页查询，最近观看倒序
 *   countByUser：统计用户记录总数
 *   delete：删除一部番的记录
 *   deleteAll：清空用户全部记录
 */
@Mapper
public interface UserPlayHistoryMapper {

    /**
     * 写入/更新续播记录：集数、进度、源名任一变化都整行覆盖。
     */
    @Insert("INSERT INTO user_play_history(username, subject_id, anime_name, cover, rule_id, rule_name, " +
            "detail_url, episode_name, episode_url, position_seconds, duration_seconds) " +
            "VALUES(#{username}, #{subjectId}, #{animeName}, #{cover}, #{ruleId}, #{ruleName}, " +
            "#{detailUrl}, #{episodeName}, #{episodeUrl}, #{positionSeconds}, #{durationSeconds}) " +
            "ON DUPLICATE KEY UPDATE anime_name = #{animeName}, cover = #{cover}, " +
            "rule_id = #{ruleId}, rule_name = #{ruleName}, detail_url = #{detailUrl}, " +
            "episode_name = #{episodeName}, episode_url = #{episodeUrl}, " +
            "position_seconds = #{positionSeconds}, duration_seconds = #{durationSeconds}, " +
            "update_time = NOW()")
    int upsert(@Param("username") String username,
               @Param("subjectId") Integer subjectId,
               @Param("animeName") String animeName,
               @Param("cover") String cover,
               @Param("ruleId") Long ruleId,
               @Param("ruleName") String ruleName,
               @Param("detailUrl") String detailUrl,
               @Param("episodeName") String episodeName,
               @Param("episodeUrl") String episodeUrl,
               @Param("positionSeconds") int positionSeconds,
               @Param("durationSeconds") int durationSeconds);

    /**
     * 查询某部番的续播记录（无记录返回 null）。
     */
    @Select("SELECT id, subject_id, anime_name, cover, rule_id, rule_name, detail_url, episode_name, " +
            "episode_url, position_seconds, duration_seconds, update_time " +
            "FROM user_play_history WHERE username = #{username} AND subject_id = #{subjectId}")
    HistoryRow selectOne(@Param("username") String username, @Param("subjectId") Integer subjectId);

    /**
     * 按用户分页查询，最近观看倒序。
     */
    @Select("SELECT id, subject_id, anime_name, cover, rule_id, rule_name, detail_url, episode_name, " +
            "episode_url, position_seconds, duration_seconds, update_time " +
            "FROM user_play_history WHERE username = #{username} " +
            "ORDER BY update_time DESC, id DESC " +
            "LIMIT #{limit} OFFSET #{offset}")
    List<HistoryRow> selectPaged(@Param("username") String username,
                                 @Param("offset") int offset,
                                 @Param("limit") int limit);

    /**
     * 统计用户记录总数。
     */
    @Select("SELECT COUNT(*) FROM user_play_history WHERE username = #{username}")
    int countByUser(@Param("username") String username);

    /**
     * 删除一部番的记录。
     */
    @Delete("DELETE FROM user_play_history WHERE username = #{username} AND subject_id = #{subjectId}")
    int delete(@Param("username") String username, @Param("subjectId") Integer subjectId);

    /**
     * 清空用户全部记录。
     */
    @Delete("DELETE FROM user_play_history WHERE username = #{username}")
    int deleteAll(@Param("username") String username);

    /**
     * 批量写入/更新续播记录：一条 SQL 覆盖一批，按 (username, subject_id) 冲突则更新。
     * 注意 VALUES() 函数在 MySQL 8.0.20 起标记为废弃（仍可用），若你的库是 8.0.19+ 想消警可改别名写法。
     */
    @Insert("<script>" +
            "INSERT INTO user_play_history(username, subject_id, anime_name, cover, rule_id, rule_name, " +
            "detail_url, episode_name, episode_url, position_seconds, duration_seconds) VALUES " +
            "<foreach collection='list' item='it' separator=','>" +
            "(#{it.username}, #{it.subjectId}, #{it.animeName}, #{it.cover}, #{it.ruleId}, #{it.ruleName}, " +
            "#{it.detailUrl}, #{it.episodeName}, #{it.episodeUrl}, #{it.positionSeconds}, #{it.durationSeconds})" +
            "</foreach>" +
            " ON DUPLICATE KEY UPDATE anime_name = VALUES(anime_name), cover = VALUES(cover), " +
            "rule_id = VALUES(rule_id), rule_name = VALUES(rule_name), detail_url = VALUES(detail_url), " +
            "episode_name = VALUES(episode_name), episode_url = VALUES(episode_url), " +
            "position_seconds = VALUES(position_seconds), duration_seconds = VALUES(duration_seconds), " +
            "update_time = NOW()" +
            "</script>")
    int upsertBatch(@Param("list") List<HistoryUpsertRow> rows);

    /**
     * 查询行映射（列名下划线转驼峰由 mybatis.configuration 统一开启）。
     */
    @Data
    class HistoryRow {
        private Long id;
        private Integer subjectId;
        private String animeName;
        private String cover;
        private Long ruleId;
        private String ruleName;
        private String detailUrl;
        private String episodeName;
        private String episodeUrl;
        private Integer positionSeconds;
        private Integer durationSeconds;
        private LocalDateTime updateTime;
    }

    /**
     * 批量 upsert 用的行对象（与查询用的 HistoryRow 分开：这个带 username）。
     */
    @Data
    class HistoryUpsertRow {
        private String username;
        private Integer subjectId;
        private String animeName;
        private String cover;
        private Long ruleId;
        private String ruleName;
        private String detailUrl;
        private String episodeName;
        private String episodeUrl;
        private int positionSeconds;
        private int durationSeconds;
    }
}
