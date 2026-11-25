package com.animation.aaa.model;

import lombok.Data;

import java.util.List;

/**
 * 站点接入探测报告：给一个站点地址，回答「这个站能不能接、该用哪种模式接、规则该怎么填」。
 * 报告本身不落库，只做诊断；确认可用后由调用方把 draftRule 保存成正式规则。
 * 字段：
 *   siteUrl / reachable / error：站点根地址与首页可达性
 *   maccms：苹果CMS 采集接口探测结果（usable 非空就是 B 档，零选择器）
 *   search / detail：搜索页与详情页的结构分析（候选选择器按命中数降序，pick 是推荐项）
 *   play：播放页直链/iframe/加密线索扫描结果
 *   verdict：一句话结论（建议 search_mode 与 reasons）
 *   usable：能否接入（有采集接口或能抽到直链）——批量探测后据此筛掉没用的站
 *   elapsedMs：整轮耗时，批量对比时用来看哪个站慢得离谱
 *   notes：排查提示，前端可原样展示
 *   draftRule：规则草稿（选择器部分可能仍需微调，入库时自己写 SQL）
 */
@Data
public class ProbeReport {

    private String siteUrl;
    private boolean reachable;
    private String error;

    private MaccmsProbe maccms;
    private PageProbe search;
    private PageProbe detail;
    private PlayProbe play;

    private String verdict;
    private boolean usable;
    private long elapsedMs;
    private List<String> notes;
    private SourceRule draftRule;

    /** 苹果CMS 采集接口探测：逐个试常见路径，usable 为第一个能返回影片列表的接口 */
    @Data
    public static class MaccmsProbe {
        private List<Endpoint> tried;
        private String usable;
    }

    /** 单个采集接口的试探结果 */
    @Data
    public static class Endpoint {
        private String url;
        private boolean ok;
        private int sampleCount;
        private String message;
    }

    /** 搜索页/详情页的结构分析结果 */
    @Data
    public static class PageProbe {
        private String url;
        private int htmlBytes;
        private String pick;
        private List<Selector> candidates;
        /** 前几个链接样例，便于判断聚类是否抓对了地方 */
        private List<String> firstLinks;
    }

    /** 一个候选选择器及其命中情况 */
    @Data
    public static class Selector {
        private String xpath;
        private int count;
        /** 容器内文本含探测关键词的个数：区分「搜索结果」与「导航链接」的最强信号 */
        private int keywordHits;
        private String sample;
        private String sampleLink;
    }

    /** 播放页诊断：有 directLinks 说明 A 档可直取，只有 hints 说明是 C 档需要无头浏览器 */
    @Data
    public static class PlayProbe {
        private String url;
        private List<String> directLinks;
        private List<String> iframes;
        private List<String> hints;
        private String verdict;
    }
}
