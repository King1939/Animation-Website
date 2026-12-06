package com.animation.aaa.mapper;

import com.animation.aaa.model.TagCount;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 标签计数物化表 bgm_tag_stat 的数据访问。
 *
 * <p>表内存的是 bgm_anime_tag 按 tag 聚合后的计数快照（标签去重后万级行），
 * 分类栏直接按计数倒序取前 N 行（走 idx_count，约 0.2ms），
 * 不再每次对 18 万行关系表做 GROUP BY（约 40ms）。
 *
 * <p>维护时机：关系表发生变更（全量重建 / 增量同步 / 详情懒补）后由 Service 打脏标记，
 * 按最小间隔节流异步重建；重建为事务内整表覆盖，读请求看到的是旧快照而非空表。
 * 方法：
 *   selectTopTags：按计数倒序取前 N 个标签（分类栏数据源）
 *   deleteAll：清空全表（重建第一步）
 *   rebuildAll：按关系表重新聚合写入
 */
@Mapper
public interface BgmTagStatMapper {

    /** 分类栏数据源：走 idx_count 直接取前 N 行，只读 N 行与表大小无关 */
    @Select("SELECT tag AS tag, anime_count AS `count` FROM bgm_tag_stat " +
            "ORDER BY anime_count DESC, tag ASC LIMIT #{limit}")
    List<TagCount> selectTopTags(@Param("limit") int limit);

    /** 加载全部有效标签名（用于目录筛选白名单，防无效 tag 穿透） */
    @Select("SELECT tag FROM bgm_tag_stat")
    List<String> selectAllTags();

    /** 全表清空（重建第一步；与 rebuildAll 同事务时读请求看到的是旧快照） */
    @Delete("DELETE FROM bgm_tag_stat")
    int deleteAll();

    /** 按关系表重新聚合写入（口径与 bgm_anime_tag 行数完全一致，标签筛选总数不会对不齐） */
    @Insert("INSERT INTO bgm_tag_stat(tag, anime_count) " +
            "SELECT tag, COUNT(*) FROM bgm_anime_tag GROUP BY tag")
    int rebuildAll();
}
