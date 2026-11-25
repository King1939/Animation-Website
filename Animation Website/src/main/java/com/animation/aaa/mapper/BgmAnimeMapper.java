package com.animation.aaa.mapper;

import com.animation.aaa.model.BgmItem;
import com.animation.aaa.model.BgmSubject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * Bangumi 全量动漫目录表 bgm_anime 的数据访问（结构同 bgm_subject，复用 BgmSubject 实体）。
 * 数据源为 /v0/subjects?type=2 分页遍历（列表接口即带回 名称/简介/标签/评分/收藏数）。
 * upsert 语义：新行 INSERT；已存在则刷新列表字段，summary 非空才覆盖。
 * 方法：
 *   upsertFull：全量/增量同步写入（插入或更新列表字段）
 *   count：本地已收录总数
 *   maxId：本地最大 subject id（新番落在尾部）
 *   selectById：按 subject id 查询单部
 *   updateDetail：详情懒补（只更新详情接口带来的字段）
 *   selectPageFiltered：目录分页（关键词/标签筛选，延迟关联深分页）
 *   countByKeyword：无标签筛选时的总数统计
 */
@Mapper
public interface BgmAnimeMapper {

    /** 全量/增量同步：插入或更新列表可提供的字段；简介为空时保留旧值 */
    @Update("INSERT INTO bgm_anime(id, name, name_cn, cover, summary, tags, air_date, " +
            "rating_score, rating_total, rating_rank, wish, doing, collect, hold, dropped, " +
            "bgm_url, sync_time) " +
            "VALUES(#{id}, #{name}, #{nameCn}, #{cover}, #{summary}, #{tags}, #{airDate}, " +
            "#{ratingScore}, #{ratingTotal}, #{ratingRank}, #{wish}, #{doing}, #{collect}, " +
            "#{hold}, #{dropped}, #{bgmUrl}, #{syncTime}) " +
            "ON DUPLICATE KEY UPDATE name = VALUES(name), name_cn = VALUES(name_cn), " +
            "cover = VALUES(cover), tags = VALUES(tags), air_date = VALUES(air_date), " +
            "rating_score = VALUES(rating_score), rating_total = VALUES(rating_total), " +
            "rating_rank = VALUES(rating_rank), wish = VALUES(wish), doing = VALUES(doing), " +
            "collect = VALUES(collect), hold = VALUES(hold), dropped = VALUES(dropped), " +
            "bgm_url = VALUES(bgm_url), sync_time = VALUES(sync_time), " +
            "summary = COALESCE(NULLIF(VALUES(summary), ''), summary)")
    int upsertFull(BgmSubject s);

    @Select("SELECT COUNT(*) FROM bgm_anime")
    int count();

    /** 本地已收录的最大 subject id（列表按 id 升序，新番 id 更大、落在尾部） */
    @Select("SELECT COALESCE(MAX(id), 0) FROM bgm_anime")
    int maxId();

    @Select("SELECT * FROM bgm_anime WHERE id = #{id}")
    BgmSubject selectById(@Param("id") Integer id);

    /** 详情懒补：只更新详情接口带来的字段（total_episodes/简介等），针对 bgm_anime */
    @Update("UPDATE bgm_anime SET summary = #{summary}, tags = #{tags}, " +
            "total_episodes = #{totalEpisodes}, rating_rank = #{ratingRank}, " +
            "wish = #{wish}, doing = #{doing}, collect = #{collect}, " +
            "hold = #{hold}, dropped = #{dropped}, detail_sync_time = #{detailSyncTime} " +
            "WHERE id = #{id}")
    int updateDetail(BgmSubject s);

    /** 目录分页读取：按评分人数倒序 = 热度序；keyword/tag 为 null 时不过滤。
     *  深分页用“延迟关联”：内层只取 25 个主键（idx_hot 覆盖索引，不回表），
     *  外层再按主键回表取 9 列（只回表 25 次）。
     *  WHERE 必须用动态 SQL 拼：若写成 (#{kw} IS NULL OR ...)，优化器会认为要回表校验
     *  name/tags，直接放弃 idx_hot 改全表扫（实测 3.5ms → 29ms），而“无筛选”是最高频路径。
     *  列顺序必须与 BgmItem record 构造参数一致。 */
    @Select("<script>SELECT a.id, a.name, a.name_cn, a.cover, a.air_weekday, " +
            "a.rating_score, a.rating_total, a.doing, a.air_date " +
            "FROM (SELECT id FROM bgm_anime " +
            "<where>" +
            "<if test='kw != null'>AND (name LIKE CONCAT('%', #{kw}, '%') OR name_cn LIKE CONCAT('%', #{kw}, '%'))</if> " +
            "<if test='tag != null'>AND FIND_IN_SET(#{tag}, tags) > 0</if>" +
            "</where> " +
            "ORDER BY rating_total DESC, id ASC LIMIT #{limit} OFFSET #{offset}) t " +
            "JOIN bgm_anime a ON a.id = t.id " +
            "ORDER BY a.rating_total DESC, a.id ASC</script>")
    List<BgmItem> selectPageFiltered(@Param("offset") int offset, @Param("limit") int limit,
                                     @Param("kw") String kw, @Param("tag") String tag);

    /** 目录总数（无标签筛选）：标签场景走 BgmAnimeTagMapper 的覆盖索引，不再用 FIND_IN_SET 全表扫 */
    @Select("SELECT COUNT(*) FROM bgm_anime WHERE (#{kw} IS NULL " +
            "OR name LIKE CONCAT('%', #{kw}, '%') OR name_cn LIKE CONCAT('%', #{kw}, '%'))")
    int countByKeyword(@Param("kw") String kw);
}
