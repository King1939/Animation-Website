package com.animation.aaa.mapper;

import com.animation.aaa.model.BgmItem;
import com.animation.aaa.model.BgmSubject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * Bangumi 当季番剧表 bgm_subject 的数据访问。
 * 列表同步用 upsert（保留已补全的详情字段）
 * 详情补全只 UPDATE 详情列；页面读取按评分人数倒序（热度）。
 * 方法：
 *   upsertBasic：列表同步（插入或仅更新基础字段）
 *   updateDetail：详情补全（只在进入详情页时进行）
 *   count：当季番剧总数
 *   selectById：按 subject id 查询单部
 *   selectAllOrderByWeekday：按更新星期排序读取当季在播番剧
 */
@Mapper
public interface BgmSubjectMapper {

    /** 列表同步：插入或仅更新基础字段（无关 summary/tags 等详情列） */
    @Update("INSERT INTO bgm_subject(id, name, name_cn, cover, air_date, air_weekday, " +
            "rating_score, rating_total, doing, bgm_url, sync_time) " +
            "VALUES(#{id}, #{name}, #{nameCn}, #{cover}, #{airDate}, #{airWeekday}, " +
            "#{ratingScore}, #{ratingTotal}, #{doing}, #{bgmUrl}, #{syncTime}) " +
            "ON DUPLICATE KEY UPDATE name = VALUES(name), name_cn = VALUES(name_cn), " +
            "cover = VALUES(cover), air_date = VALUES(air_date), air_weekday = VALUES(air_weekday), " +
            "rating_score = VALUES(rating_score), rating_total = VALUES(rating_total), " +
            "doing = VALUES(doing), bgm_url = VALUES(bgm_url), sync_time = VALUES(sync_time)")
    int upsertBasic(BgmSubject s);

    /** 详情补全：只更新详情接口带来的字段 */
    @Update("UPDATE bgm_subject SET summary = #{summary}, tags = #{tags}, " +
            "total_episodes = #{totalEpisodes}, rating_rank = #{ratingRank}, " +
            "wish = #{wish}, doing = #{doing}, collect = #{collect}, " +
            "hold = #{hold}, dropped = #{dropped}, detail_sync_time = #{detailSyncTime} " +
            "WHERE id = #{id}")
    int updateDetail(BgmSubject s);

    @Select("SELECT COUNT(*) FROM bgm_subject")
    int count();

    @Select("SELECT * FROM bgm_subject WHERE id = #{id}")
    BgmSubject selectById(@Param("id") Integer id);

    /** 当季全部在播番剧（按更新星期升序 + 热度倒序）*/
    @Select("SELECT id, name, name_cn, cover, air_weekday, rating_score, rating_total, doing, air_date " +
            "FROM bgm_subject ORDER BY air_weekday ASC, rating_total DESC, id ASC")
    List<BgmItem> selectAllOrderByWeekday();
}
