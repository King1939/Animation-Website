package com.animation.aaa.mapper;

import com.animation.aaa.model.TagCount;
import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 推荐模块数据访问：用户信号、信号标签、候选召回、IDF、共现、热门池。
 * 全部为只读查询，不改任何表；写入仍由各归属模块负责。
 * 方法：
 *   selectCollectionSignals：用户追番信号（最近更新在前）
 *   selectHistorySignals：用户播放历史信号（最近观看在前）
 *   selectSignalTags：按 id 批量取标签与标题（bgm_anime 优先，bgm_subject 兜底）
 *   selectCandidatePool：按画像标签走倒排索引召回候选
 *   selectTagDf：画像标签的文档频率（算 IDF）
 *   selectCollectionCooccurrence：收藏共现（同好还收藏了什么）
 *   selectHistoryCooccurrence：播放共现（同好还看了什么）
 *   selectHotPool：全库热门高分池（冷启动）
 */
@Mapper
public interface RecommendMapper {

    /** 用户追番信号：状态 + 更新时间（权重计算要用近度） */
    @Select("SELECT subject_id AS subjectId, status AS status, update_time AS updateTime " +
            "FROM user_collection WHERE username = #{username} " +
            "ORDER BY update_time DESC LIMIT #{limit}")
    List<CollectionSignalRow> selectCollectionSignals(@Param("username") String username,
                                                      @Param("limit") int limit);

    /** 用户播放历史信号：进度 + 时长 + 更新时间（权重计算要用进度与近度） */
    @Select("SELECT subject_id AS subjectId, position_seconds AS positionSeconds, " +
            "duration_seconds AS durationSeconds, update_time AS updateTime " +
            "FROM user_play_history WHERE username = #{username} " +
            "ORDER BY update_time DESC LIMIT #{limit}")
    List<HistorySignalRow> selectHistorySignals(@Param("username") String username,
                                                @Param("limit") int limit);

    /**
     * 按 id 批量取标签与标题：bgm_anime 在前（pri=1），bgm_subject 兜底（pri=2）。
     * 结果按 id、pri 排序，调用方保留每个 id 的首行即可实现「优先前者、缺失回退」。
     */
    @Select("<script>" +
            "SELECT t.id AS subjectId, t.tags AS tags, t.name AS name, t.name_cn AS nameCn FROM (" +
            "SELECT id, tags, name, name_cn, 1 AS pri FROM bgm_anime WHERE id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            " UNION ALL " +
            "SELECT id, tags, name, name_cn, 2 AS pri FROM bgm_subject WHERE id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            ") t ORDER BY t.id ASC, t.pri ASC" +
            "</script>")
    List<SignalTagRow> selectSignalTags(@Param("ids") List<Integer> ids);

    /**
     * 按画像标签召回候选：命中标签数（matched）优先、热度次之。
     * 已收藏/已观看/已丢弃的番剧由 excludeIds 排除；评分人数太少的条目直接过滤。
     */
    @Select("<script>" +
            "SELECT a.id AS id, a.name AS name, a.name_cn AS nameCn, a.cover AS cover, " +
            "a.rating_score AS ratingScore, a.rating_total AS ratingTotal, a.tags AS tags, " +
            "COUNT(*) AS matched " +
            "FROM bgm_anime_tag t JOIN bgm_anime a ON a.id = t.anime_id " +
            "WHERE t.tag IN " +
            "<foreach collection='tags' item='tag' open='(' separator=',' close=')'>#{tag}</foreach>" +
            " AND a.rating_total >= 30 " +
            "<if test='excludeIds != null and excludeIds.size() > 0'>" +
            "AND a.id NOT IN " +
            "<foreach collection='excludeIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</if>" +
            " GROUP BY a.id, a.name, a.name_cn, a.cover, a.rating_score, a.rating_total, a.tags " +
            "ORDER BY matched DESC, a.rating_total DESC " +
            "LIMIT #{limit}" +
            "</script>")
    List<CandidateRow> selectCandidatePool(@Param("tags") List<String> tags,
                                           @Param("excludeIds") List<Integer> excludeIds,
                                           @Param("limit") int limit);

    /** 画像标签的文档频率：IDF = log(1 + 语料条数 / df) */
    @Select("<script>" +
            "SELECT tag AS tag, COUNT(*) AS `count` FROM bgm_anime_tag WHERE tag IN " +
            "<foreach collection='tags' item='tag' open='(' separator=',' close=')'>#{tag}</foreach>" +
            " GROUP BY tag" +
            "</script>")
    List<TagCount> selectTagDf(@Param("tags") List<String> tags);

    /**
     * 收藏共现：以用户自己的收藏为种子，找「同好也收藏了什么」。
     * 返回 (候选番, 种子番, 共现人数)，由 Java 侧按候选聚合。
     */
    @Select("<script>" +
            "SELECT c2.subject_id AS subjectId, c1.subject_id AS seedId, COUNT(*) AS co " +
            "FROM user_collection c1 " +
            "JOIN user_collection c2 ON c2.username = c1.username AND c2.subject_id &lt;&gt; c1.subject_id " +
            "WHERE c1.username &lt;&gt; #{username} AND c1.subject_id IN " +
            "<foreach collection='seedIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            " GROUP BY c2.subject_id, c1.subject_id " +
            "ORDER BY co DESC LIMIT #{limit}" +
            "</script>")
    List<CooccurrenceRow> selectCollectionCooccurrence(@Param("username") String username,
                                                       @Param("seedIds") List<Integer> seedIds,
                                                       @Param("limit") int limit);

    /** 播放共现：结构与收藏共现一致，权重在 Java 侧乘 0.6 */
    @Select("<script>" +
            "SELECT h2.subject_id AS subjectId, h1.subject_id AS seedId, COUNT(*) AS co " +
            "FROM user_play_history h1 " +
            "JOIN user_play_history h2 ON h2.username = h1.username AND h2.subject_id &lt;&gt; h1.subject_id " +
            "WHERE h1.username &lt;&gt; #{username} AND h1.subject_id IN " +
            "<foreach collection='seedIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            " GROUP BY h2.subject_id, h1.subject_id " +
            "ORDER BY co DESC LIMIT #{limit}" +
            "</script>")
    List<CooccurrenceRow> selectHistoryCooccurrence(@Param("username") String username,
                                                    @Param("seedIds") List<Integer> seedIds,
                                                    @Param("limit") int limit);

    /** 冷启动热门池：评分人数充足且高分，按「评分 × 热度对数」倒序 */
    @Select("SELECT id, name, name_cn AS nameCn, cover, " +
            "rating_score AS ratingScore, rating_total AS ratingTotal, tags " +
            "FROM bgm_anime " +
            "WHERE rating_total >= 500 AND rating_score >= 7.5 " +
            "ORDER BY rating_score * LOG10(rating_total + 10) DESC, id ASC " +
            "LIMIT #{limit}")
    List<HotRow> selectHotPool(@Param("limit") int limit);

    /* ==================== 行映射 ==================== */

    @Data
    class CollectionSignalRow {
        private Integer subjectId;
        private String status;
        private LocalDateTime updateTime;
    }

    @Data
    class HistorySignalRow {
        private Integer subjectId;
        private Integer positionSeconds;
        private Integer durationSeconds;
        private LocalDateTime updateTime;
    }

    @Data
    class SignalTagRow {
        private Integer subjectId;
        private String tags;
        private String name;
        private String nameCn;
    }

    @Data
    class CandidateRow {
        private Integer id;
        private String name;
        private String nameCn;
        private String cover;
        private Double ratingScore;
        private Integer ratingTotal;
        private String tags;
        private Integer matched;
    }

    @Data
    class CooccurrenceRow {
        private Integer subjectId;
        private Integer seedId;
        private Integer co;
    }

    @Data
    class HotRow {
        private Integer id;
        private String name;
        private String nameCn;
        private String cover;
        private Double ratingScore;
        private Integer ratingTotal;
        private String tags;
    }
}
