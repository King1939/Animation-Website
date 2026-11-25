package com.animation.aaa.mapper;

import com.animation.aaa.model.SourceRule;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 视频源规则 Mapper（source_rule 表）。
 * 规则是配置而非代码：新增站点插入一行即可，引擎按 mode 选择解析策略。
 * 规则只读：增删改直接操作 source_rule 表，这里只留引擎需要的查询与健康度回写。
 * 方法：
 *   listEnabled：启用中的规则，按权重倒序（聚合搜索用）
 *   getById：按 id 取单条规则
 *   updateHealth：更新健康度与成功率
 *   insert / deleteById：仅集成测试造数据与清理用，运行时不调用
 */
@Mapper
public interface SourceRuleMapper {

    @Select("SELECT * FROM source_rule WHERE enabled = 1 ORDER BY weight DESC, id ASC")
    List<SourceRule> listEnabled();

    @Select("SELECT * FROM source_rule WHERE id = #{id}")
    SourceRule getById(@Param("id") Long id);

    @Insert("INSERT INTO source_rule(name, base_url, search_url, use_post, search_mode, chapter_mode, " +
            "search_list, search_name, search_result, chapter_roads, chapter_result, " +
            "search_api_cfg, chapter_api_cfg, mac_cms_api, match_video_url, user_agent, referer, api_headers, " +
            "play_cfg, weight, enabled) " +
            "VALUES(#{name}, #{baseUrl}, #{searchUrl}, #{usePost}, #{searchMode}, #{chapterMode}, " +
            "#{searchList}, #{searchName}, #{searchResult}, #{chapterRoads}, #{chapterResult}, " +
            "#{searchApiCfg}, #{chapterApiCfg}, #{macCmsApi}, #{matchVideoUrl}, #{userAgent}, #{referer}, " +
            "#{apiHeaders}, #{playCfg}, #{weight}, #{enabled})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SourceRule rule);

    @Delete("DELETE FROM source_rule WHERE id = #{id}")
    int deleteById(@Param("id") Long id);

    @Update("UPDATE source_rule SET health_status = #{status}, success_rate = #{rate} WHERE id = #{id}")
    int updateHealth(@Param("id") Long id, @Param("status") String status, @Param("rate") Double rate);
}
