package com.animation.aaa.controller;

import com.animation.aaa.model.Result;
import com.animation.aaa.model.BgmDetail;
import com.animation.aaa.model.BgmPage;
import com.animation.aaa.model.CatalogStatus;
import com.animation.aaa.model.TagCount;
import com.animation.aaa.model.WeekdayGroup;
import com.animation.aaa.service.AnimeService;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;

/**
 * 番剧数据控制器：番剧列表/目录/详情等查询接口，查询本地库
 * 封面为 lain.bgm.tv URL 接口获取
 * 方法：
 *   seasonByWeekday：当季番剧按更新星期分组（首页七栏展示）
 *   catalog：番剧目录分页（关键词搜索 + 标签筛选）
 *   catalogTags：目录分类栏 Top 题材标签
 *   detail：单部番剧详情（详情未补全时后台回源补一次）
 *   catalogStatus：查询全量目录同步进度（只读）
 */
@Controller
public class AnimeController {

    private final AnimeService animeService;

    public AnimeController(AnimeService animeService) {
        this.animeService = animeService;
    }

    /** 当季番剧按更新星期（周一~周日）分组，首页分栏展示用 */
    @GetMapping("/api/anime/season/weekday")
    @ResponseBody
    public Result<List<WeekdayGroup>> seasonByWeekday() {
        return Result.success("获取成功", animeService.getSeasonByWeekday());
    }

    /** 番剧目录分页（读全量表 bgm_anime，按热度倒序；keyword 可按原名/中文名搜索，tag 可按分类筛选） */
    @GetMapping("/api/anime/catalog")
    @ResponseBody
    public Result<BgmPage> catalog(@RequestParam(defaultValue = "1") int page,
                                   @RequestParam(defaultValue = "25") int size,
                                   @RequestParam(required = false) String keyword,
                                   @RequestParam(required = false) String tag) {
        return Result.success("获取成功", animeService.getCatalogPage(page, size, keyword, tag));
    }

    /** 目录分类栏：全表标签按出现次数倒序取前 N（默认 20）*/
    @GetMapping("/api/anime/catalog/tags")
    @ResponseBody
    public Result<List<TagCount>> catalogTags(@RequestParam(defaultValue = "20") int limit) {
        return Result.success("获取成功", animeService.getTopTags(limit));
    }

    /** 番剧详情：根据 Bangumi subject ID 从本地库读取单部作品的完整信息 */
    @GetMapping("/api/anime/detail")
    @ResponseBody
    public Result<BgmDetail> detail(@RequestParam Integer id) {
        BgmDetail detail = animeService.getDetail(id);
        if (detail == null) {
            return Result.error("未找到该番剧数据，可能尚未同步入库");
        }
        return Result.success("获取成功", detail);
    }

    /* ==================== 全量目录（bgm_anime）运维状态 ==================== */

    /**
     * 全量重建已不再提供 HTTP 触发入口：由 CatalogBootstrapRunner 在启动阶段
     * 按“空库自愈 / --anime.catalog.rebuild=true”触发，公网无法触达，本接口只读。
     * 全量目录同步状态：是否运行中 / 上游 total / 本轮已处理 / 本地已收录条数与最大 id
     */
    @GetMapping("/api/anime/admin/catalog-status")
    @ResponseBody
    public Result<CatalogStatus> catalogStatus() {
        return Result.success("获取成功", animeService.getCatalogStatus());
    }
}
