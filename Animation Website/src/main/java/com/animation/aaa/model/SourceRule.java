package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频源规则：一条记录描述一个资源站点的搜索 / 分集 / 直链解析方式。
 * 新增站点只需插入一条规则，不需要改代码；规则内容由使用者自行填写。
 * searchMode：xpath（抓网页，选择器为 XPath）/ api（抓 JSON 接口）/ maccms（苹果 CMS 采集接口）
 * chapterMode：xpath / api，分集解析方式
 * apiHeaders：附加请求头（每行 key: value），现代 SPA 站的 X-App-Name / Authorization 放这里
 * matchVideoUrl：自定义直链正则，留空使用内置 m3u8/mp4 正则
 * playCfg：多段播放解析，用于「接口给中间页 → 页面提片段 → 拼 CDN 地址」这类多跳链路
 */
@Data
public class SourceRule {

    private Long id;
    /** 规则名/资源站名 */
    private String name;
    /** 站点根地址，用于拼接相对链接 */
    private String baseUrl;
    /** 搜索地址模板，含 @keyword 占位符 */
    private String searchUrl;
    /** 搜索是否用 POST 表单：0 否 1 是 */
    private Integer usePost;
    /** 搜索模式：xpath/api/maccms */
    private String searchMode;
    /** 分集模式：xpath/api */
    private String chapterMode;
    /** 搜索结果列表选择器 */
    private String searchList;
    /** 搜索结果名称选择器（相对列表项） */
    private String searchName;
    /** 搜索结果详情页链接选择器（相对列表项） */
    private String searchResult;
    /** 详情页线路容器选择器 */
    private String chapterRoads;
    /** 线路内分集选择器（相对线路容器） */
    private String chapterResult;
    /** api 模式搜索配置(JSON)，预留 */
    private String searchApiCfg;
    /** api 模式分集配置(JSON)，预留 */
    private String chapterApiCfg;
    /** maccms 采集接口根地址 */
    private String macCmsApi;
    /** 自定义直链正则 */
    private String matchVideoUrl;
    /** 多段播放解析：url/urlField/regex/template/idParam 逐行配置，配了它就不再只用 matchVideoUrl 一跳 */
    private String playCfg;
    /** 请求 User-Agent */
    private String userAgent;
    /** 请求 Referer（留空用 baseUrl） */
    private String referer;
    /** 附加请求头：每行一条 key: value，自定义头与鉴权 token 都放这里 */
    private String apiHeaders;
    /** 聚合排序权重，越大越优先 */
    private Integer weight;
    /** 是否启用：0 否 1 是 */
    private Integer enabled;
    /** 健康度：UP/DOWN/UNKNOWN */
    private String healthStatus;
    /** 最近成功率 0~1 */
    private Double successRate;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
