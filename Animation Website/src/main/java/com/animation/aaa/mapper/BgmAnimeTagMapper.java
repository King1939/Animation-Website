package com.animation.aaa.mapper;

import com.animation.aaa.model.TagCount;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 番剧标签关系表 bgm_anime_tag 的数据访问。
 *
 * <p>表结构为 (tag, anime_id) 联合主键，等价于 tags 列的“拆逗号反向索引”：
 * <ul>
 *   <li>按标签 COUNT 走覆盖索引，只读命中行（约 0.3ms），替代 FIND_IN_SET 全表扫描（约 14ms）；</li>
 *   <li>按标签 GROUP BY 统计走覆盖索引全扫（约 40ms），替代递归 CTE 物化 18 万行（约 440ms）。</li>
 * </ul>
 *
 * <p>维护时机：全量同步后整表重建；增量同步/详情补全按 anime_id 先删后插。
 * 表内只存 bgm_anime.tags 列里的标签（列表/详情各取按人数排序前 8 个），与原先 FIND_IN_SET 口径一致。
 * 方法：
 *   deleteAll：清空全表（重建第一步）
 *   rebuildAll：按 bgm_anime.tags 递归 CTE 拆分重写
 *   deleteByAnimeId：删除单部番剧的全部标签关系
 *   insertTags：批量写入单部番剧的标签关系
 *   countByTag：标签命中数（覆盖索引）
 *   countByTagAndKeyword：标签 + 关键词命中数
 *   selectTopTags：分类栏 Top 标签统计
 */
@Mapper
public interface BgmAnimeTagMapper {

    /** 全表清空（重建第一步；与 rebuildAll 同事务时读请求看到的是旧快照，不会读到空表） */
    @Delete("DELETE FROM bgm_anime_tag")
    int deleteAll();

    /** 按 bgm_anime.tags 重新拆分写入（递归 CTE，与增量维护的拆分规则一致；INSERT IGNORE 兼容重复标签） */
    @Insert("INSERT IGNORE INTO bgm_anime_tag(tag, anime_id) " +
            "WITH RECURSIVE split AS (" +
            "SELECT id, SUBSTRING_INDEX(tags, ',', 1) AS tag, " +
            "CASE WHEN LOCATE(',', tags) > 0 " +
            "THEN SUBSTRING(tags, CHAR_LENGTH(SUBSTRING_INDEX(tags, ',', 1)) + 2) ELSE '' END AS rest " +
            "FROM bgm_anime WHERE tags IS NOT NULL AND tags <> '' " +
            "UNION ALL " +
            "SELECT id, SUBSTRING_INDEX(rest, ',', 1), " +
            "CASE WHEN LOCATE(',', rest) > 0 " +
            "THEN SUBSTRING(rest, CHAR_LENGTH(SUBSTRING_INDEX(rest, ',', 1)) + 2) ELSE '' END " +
            "FROM split WHERE rest <> '') " +
            "SELECT LEFT(TRIM(tag), 64), id FROM split WHERE TRIM(tag) <> ''")
    int rebuildAll();

    /** 单部番剧的标签重算：先删该 id 的全部关系，再批量插入新标签 */
    @Delete("DELETE FROM bgm_anime_tag WHERE anime_id = #{animeId}")
    int deleteByAnimeId(@Param("animeId") int animeId);

    @Insert("<script>INSERT IGNORE INTO bgm_anime_tag(tag, anime_id) VALUES " +
            "<foreach collection='tags' item='t' separator=','>(#{t}, #{animeId})</foreach></script>")
    int insertTags(@Param("animeId") int animeId, @Param("tags") List<String> tags);

    /** 标签命中数：覆盖索引范围扫描，只读命中行 */
    @Select("SELECT COUNT(*) FROM bgm_anime_tag WHERE tag = #{tag}")
    int countByTag(@Param("tag") String tag);

    /** 标签 + 关键词命中数（kw 非空时调用）：关系表驱动（命中几百~几千行）回表做 LIKE，避免全表扫描 */
    @Select("SELECT COUNT(*) FROM bgm_anime_tag t STRAIGHT_JOIN bgm_anime a ON a.id = t.anime_id " +
            "WHERE t.tag = #{tag} AND (a.name LIKE CONCAT('%', #{kw}, '%') " +
            "OR a.name_cn LIKE CONCAT('%', #{kw}, '%'))")
    int countByTagAndKeyword(@Param("tag") String tag, @Param("kw") String kw);

    /** 兜底加载全部有效标签名（物化表为空时使用） */
    @Select("SELECT DISTINCT tag FROM bgm_anime_tag")
    List<String> selectAllTags();

    /** 分类栏数据源：覆盖索引全扫 + 按 tag 聚合，取出现次数最多的前 N 个 */
    @Select("SELECT tag AS tag, COUNT(*) AS `count` FROM bgm_anime_tag " +
            "GROUP BY tag ORDER BY `count` DESC, tag ASC LIMIT #{limit}")
    List<TagCount> selectTopTags(@Param("limit") int limit);
}
