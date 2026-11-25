package com.animation.aaa.controller;

import com.animation.aaa.model.ProbeReport;
import com.animation.aaa.model.Result;
import com.animation.aaa.model.SourcePlayInfo;
import com.animation.aaa.model.SourceRoad;
import com.animation.aaa.model.SourceRuleBrief;
import com.animation.aaa.model.SourceSearchItem;
import com.animation.aaa.service.SourceService;
import com.animation.aaa.source.SourceProbe;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;

/**
 * 视频源接口：搜索 / 分集 / 播放地址，外加只读的站点探测。
 * 规则的增删改查不在这一层：规则是配置不是业务数据，直接改 source_rule 表即可。
 * 不提供写接口的原因：写规则等价于让服务器替调用方去访问任意地址，登录用户不该有这个能力。
 * 方法：
 *   enabledRules：启用中的规则摘要（id + 名字），前端画源切换按钮用
 *   probe：探测一个站点能不能接、用哪种模式接，并给出规则草稿（只读，不落库）
 *   probeBatch：一次探测多个站，按「能用优先」排序，用于批量筛源
 *   search：搜索（带 ruleId 只查这一条规则，不带则查全部）
 *   chapters：某条规则下的线路与分集
 *   play：解析某集的真实直链，并返回可播的代理地址（refresh=1 跳过缓存强制回源）
 */
@Controller
@RequestMapping("/api/source")
public class SourceController {

    private final SourceService sourceService;
    private final SourceProbe sourceProbe;

    public SourceController(SourceService sourceService, SourceProbe sourceProbe) {
        this.sourceService = sourceService;
        this.sourceProbe = sourceProbe;
    }

    /** 启用中的规则摘要：前端先拿它画出按钮，再逐页懒加载搜索结果 */
    @GetMapping("/rules/enabled")
    @ResponseBody
    public Result<List<SourceRuleBrief>> enabledRules() {
        return Result.success("获取成功", sourceService.enabledRules());
    }

    /**
     * 站点接入探测：site 传站点地址（带不带路径都行，只取域名），keyword 缺省时从首页推断。
     * 返回报告 + draftRule，确认可用后直接把字段写进 source_rule 落一行。
     * 会依次抓首页/搜索页/详情页/播放页，耗时通常 2~10 秒，属人工触发的诊断操作。
     */
    @GetMapping("/probe")
    @ResponseBody
    public Result<ProbeReport> probe(@RequestParam String site,
                                     @RequestParam(required = false) String keyword) {
        return Result.success("探测完成", sourceProbe.probe(site, keyword));
    }

    /**
     * 批量探测：body 直接传站点地址数组（最多 30 个），内部并发跑，单站 25 秒预算。
     * 返回按「能用优先、快的在前」排序，能用的那条直接拿 draftRule 去库里落一行。
     */
    @PostMapping("/probe/batch")
    @ResponseBody
    public Result<List<ProbeReport>> probeBatch(@RequestBody List<String> sites,
                                                @RequestParam(required = false) String keyword) {
        List<ProbeReport> list = sourceProbe.probeBatch(sites, keyword);
        long usable = list.stream().filter(ProbeReport::isUsable).count();
        return Result.success("探测完成：" + usable + " / " + list.size() + " 个可用", list);
    }

    /**
     * 搜索：ruleId 为空时问所有启用的规则，给了就只问这一条。
     * 前端按源分页、只在用户切到那一页时才请求，默认只查排头的那一个源。
     */
    @GetMapping("/search")
    @ResponseBody
    public Result<List<SourceSearchItem>> search(@RequestParam String keyword,
                                                 @RequestParam(required = false) Long ruleId) {
        List<SourceSearchItem> items = sourceService.search(keyword, ruleId);
        // 没结果不是错误：可能只是这部番在已配置的源里没有，前端自行提示即可
        return Result.success(items.isEmpty() ? "没有搜到结果" : "搜索成功", items);
    }

    /** 分集：detailUrl 来自搜索结果；maccms 规则会带 maccms:// 标记 */
    @GetMapping("/chapters")
    @ResponseBody
    public Result<List<SourceRoad>> chapters(@RequestParam Long ruleId,
                                             @RequestParam String url) {
        try {
            return Result.success("获取成功", sourceService.chapters(ruleId, url));
        } catch (Exception e) {
            return Result.error(e.getMessage());
        }
    }

    /**
     * 播放：返回直链 + 代理地址（前端统一播 proxyUrl）。
     * refresh=1 跳过直链缓存强制回源：缓存有效期内的直链可能已被上游时效签名作废，前端播失败时会重试一次。
     */
    @GetMapping("/play")
    @ResponseBody
    public Result<SourcePlayInfo> play(@RequestParam Long ruleId,
                                       @RequestParam String url,
                                       @RequestParam(required = false, defaultValue = "false") boolean refresh) {
        try {
            return Result.success("解析成功", sourceService.play(ruleId, url, refresh));
        } catch (Exception e) {
            return Result.error(e.getMessage());
        }
    }
}
