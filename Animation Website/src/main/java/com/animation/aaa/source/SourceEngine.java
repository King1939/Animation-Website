package com.animation.aaa.source;

import com.animation.aaa.model.SourceRoad;
import com.animation.aaa.model.SourceRule;
import com.animation.aaa.model.SourceSearchItem;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 视频源解析引擎：把「规则配置」翻译成「搜索结果 / 分集列表 / 视频直链」。
 * 三种搜索模式：
 *   xpath  ：抓搜索页 HTML，用规则里的 XPath 取结果（最通用）
 *   maccms ：走苹果 CMS 采集接口 JSON（无需选择器）
 *   api    ：抓 JSON 接口，按 cfg 里的字段名取值
 * 两种分集方式：
 *   xpath  ：抓详情页 HTML，先取线路容器再取集
 *   api    ：抓 JSON 接口；支持两段式（pre_url 先取线路 code，再用 @pre 拼分集地址）
 * 直链解析有两种：
 *   一跳（默认）：抓播放页 HTML + match_video_url 正则抽绝对地址
 *   多段（play_cfg）：接口给中间页 → 页面提片段 → 模板拼 CDN 地址，适合 CDN 地址靠拼接得出的站
 * 本类只做「解析」，不做并发、不写库、不生成代理地址，那些在 SourceService 里。
 * 方法：
 *   search：关键词 → 搜索结果
 *   chapters：详情页 → 线路与分集
 *   resolveDirect：播放页 → 视频直链（已是直链则原样返回）
 */
@Component
public class SourceEngine {

    private static final Duration TIMEOUT = Duration.ofSeconds(12);
    /** 线路标题选择器分隔符：chapterRoads 可写成 "线路容器XPath||标题XPath" */
    private static final String TITLE_SEP = "||";

    private final SourceHttp http;
    private final Maccms maccms;

    public SourceEngine(SourceHttp http, Maccms maccms) {
        this.http = http;
        this.maccms = maccms;
    }

    /** 末尾季数/续作后缀：如 " 第二季"、" 第2部分"、" 2"、" Season 2" */
    private static final Pattern SEASON_SUFFIX = Pattern.compile(
            "(?:\\s*(?:第[0-9一二三四五六七八九十百]+[季期部](?:分)?|Season\\s*\\d+|Part\\s*\\d+|S\\d+)|\\s+\\d+)$",
            Pattern.CASE_INSENSITIVE);
    /** 末尾常见句末标点 */
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[。！？!?…~～]+$");
    /** 副标题分隔符（优先用逗号/间隔号/破折号拆分，保留冒号后的主系列名如「赛博朋克：边缘行者」） */
    private static final Pattern SUBTITLE_SEP = Pattern.compile("[，,‧·—～~]");

    /** 搜索：按 searchMode 分派；完整标题 0 命中时自动用清洗后的核心标题兜底重试（最多 2 次）。 */
    public List<SourceSearchItem> search(SourceRule rule, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        String trimmed = keyword.trim();
        List<SourceSearchItem> items = searchOnce(rule, trimmed);
        if (!items.isEmpty()) {
            return items;
        }
        for (String fallback : fallbackKeywords(trimmed)) {
            items = searchOnce(rule, fallback);
            if (!items.isEmpty()) {
                return items;
            }
        }
        return List.of();
    }

    private List<SourceSearchItem> searchOnce(SourceRule rule, String kw) {
        String mode = mode(rule.getSearchMode(), "xpath");
        return switch (mode) {
            case "maccms" -> maccms.search(rule, kw);
            case "api" -> searchByApi(rule, kw);
            default -> searchByXpath(rule, kw);
        };
    }

    /**
     * 标题兜底清洗（仅在原词 0 命中时触发，最多产出 2 个候选）：
     *   1. 去末尾标点与季数后缀（如「赛博朋克：边缘行者 2」→「赛博朋克：边缘行者」、「冰之城墙 第二季」→「冰之城墙」）
     *   2. 副标题截断或轻小说超长标题取前缀（如「世界最强的魔女，就此开始」→「世界最强的魔女」→ 去掉「的」/取主词）
     */
    static List<String> fallbackKeywords(String keyword) {
        List<String> out = new ArrayList<>(2);
        String base = TRAILING_PUNCT.matcher(keyword.trim()).replaceAll("").trim();
        String noSeason = SEASON_SUFFIX.matcher(base).replaceAll("").trim();
        noSeason = TRAILING_PUNCT.matcher(noSeason).replaceAll("").trim();
        if (!noSeason.isBlank() && !noSeason.equals(keyword) && noSeason.length() >= 2) {
            out.add(noSeason);
        }

        String shorter = null;
        Matcher sep = SUBTITLE_SEP.matcher(noSeason);
        if (sep.find() && sep.start() >= 3) {
            shorter = noSeason.substring(0, sep.start()).trim();
        } else if (noSeason.contains("：") || noSeason.contains(":")) {
            int idx = noSeason.indexOf('：') >= 0 ? noSeason.indexOf('：') : noSeason.indexOf(':');
            String right = noSeason.substring(idx + 1).trim();
            String left = noSeason.substring(0, idx).trim();
            shorter = right.length() >= 3 ? right : (left.length() >= 3 ? left : null);
        } else if (noSeason.length() > 10) {
            shorter = noSeason.substring(0, 6).trim();
        }

        // 若截断后仍带「的」（如「世界最强的魔女」对应「世界最强魔女」），去掉助词「的」提高召回
        if (shorter != null && shorter.equals(noSeason) && shorter.contains("的") && shorter.length() >= 4) {
            shorter = shorter.replace("的", "");
        } else if (shorter != null && shorter.contains("的") && shorter.length() >= 5 && out.isEmpty()) {
            out.add(shorter);
            shorter = shorter.replace("的", "");
        }

        if (shorter != null && shorter.length() >= 2 && !shorter.equals(keyword) && !out.contains(shorter)) {
            out.add(shorter);
        }
        return out.size() > 2 ? out.subList(0, 2) : out;
    }

    /** 分集：maccms 标记地址回查采集接口，api 模式抓 JSON，其余抓页面解析。 */
    public List<SourceRoad> chapters(SourceRule rule, String detailUrl) {
        if (detailUrl == null || detailUrl.isBlank()) {
            throw new IllegalArgumentException("缺少详情页地址");
        }
        if ("api".equals(mode(rule.getChapterMode(), "xpath"))) {
            return chaptersByApi(rule, detailUrl);
        }
        if (Maccms.isMarked(detailUrl)) {
            return maccms.chapters(rule, Maccms.vodIdOf(detailUrl));
        }
        String html = fetch(rule, detailUrl, null);
        Document doc = Jsoup.parse(html, detailUrl);
        return parseRoads(rule, doc, detailUrl);
    }

    /** 解析直链：本身是媒体地址就直接用，否则抓播放页用正则抽取。 */
    public String resolveDirect(SourceRule rule, String playUrl) {
        if (playUrl == null || playUrl.isBlank()) {
            throw new IllegalArgumentException("缺少播放地址");
        }
        if (SourceUrls.isMediaUrl(playUrl)) {
            return playUrl;
        }
        if (Maccms.isMarked(playUrl)) {
            List<SourceRoad> roads = maccms.chapters(rule, Maccms.vodIdOf(playUrl));
            for (SourceRoad road : roads) {
                if (!road.getUrls().isEmpty()) {
                    return road.getUrls().get(0);
                }
            }
            throw new IllegalStateException("采集接口未返回可播放地址");
        }
        if (!isBlank(rule.getPlayCfg())) {
            return resolveByPlayCfg(rule, playUrl, parseCfg(rule.getPlayCfg()));
        }
        String html = fetch(rule, playUrl, null);
        String link = DirectLink.find(html, playUrl, rule.getMatchVideoUrl());
        if (link == null) {
            throw new IllegalStateException("播放页未解析到直链：需改用接口模式，或规则里的 match_video_url 正则");
        }
        return link;
    }

    /* ==================== 播放：多段解析 ==================== */

    /**
     * 多段播放解析：把「接口给中间页 → 页面提片段 → 拼 CDN 地址」这类多跳链路写成配置。
     * 五段按固定顺序执行，每一段都可以省略：
     *   idParam  从播放地址的查询串里取哪个参数作为 {id}（不配则用路径末段）
     *   url      请求地址，支持 {id} 与 {url} 占位
     *   urlField 上一段响应是 JSON 时取哪个字段（如 data）
     *   regex    拿到页面后用正则抽第 1 组（当前值是 URL 时会先抓页面再抽）
     *   template 最终地址，{v}=抽到的值，{id}、{url} 同上
     * <p>
     * 之所以不写成一串 pipes，是因为站与站之间差别就在「哪一段有什么」，
     * 用命名参数排列比堆正则更好改。
     */
    private String resolveByPlayCfg(SourceRule rule, String playUrl, Map<String, String> cfg) {
        String id = cfg.containsKey("idParam")
                ? paramOf(playUrl, cfg.get("idParam"))
                : lastSegment(playUrl);
        if (isBlank(id)) {
            throw new IllegalStateException("规则 " + rule.getName() + " 的 play_cfg 取不到 {id}，检查 idParam");
        }
        String cur = playUrl;

        String api = cfg.get("url");
        if (!isBlank(api)) {
            String resp = fetch(rule, fill(api, id, playUrl), null);
            String field = cfg.get("urlField");
            cur = isBlank(field) ? resp.trim() : JsonLite.getString(resp, field);
            if (isBlank(cur)) {
                throw new IllegalStateException("规则 " + rule.getName() + " 的 play_cfg 接口响应里没有"
                        + (isBlank(field) ? "内容" : "字段 " + field));
            }
        }

        String regex = cfg.get("regex");
        if (!isBlank(regex)) {
            String page = isHttpUrl(cur) ? fetch(rule, cur, null) : cur;
            String hit = extractGroup(page, regex);
            if (isBlank(hit)) {
                throw new IllegalStateException("规则 " + rule.getName() + " 的 play_cfg 正则没有命中：" + regex);
            }
            cur = hit;
        }

        String tpl = cfg.get("template");
        return isBlank(tpl) ? cur : fill(tpl.replace("{v}", cur), id, playUrl);
    }

    /** 占位符替换：{id} 为提取到的标识，{url} 为原始播放地址。 */
    private String fill(String tpl, String id, String playUrl) {
        return tpl.replace("{id}", id).replace("{url}", playUrl);
    }

    /** 取查询串里某个参数的值（没有该参数时返回空串）。 */
    private String paramOf(String url, String name) {
        int q = url.indexOf('?');
        if (q < 0 || q >= url.length() - 1 || isBlank(name)) {
            return "";
        }
        for (String pair : url.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name.trim())) {
                return pair.substring(eq + 1);
            }
        }
        return "";
    }

    private boolean isHttpUrl(String s) {
        return s.startsWith("http://") || s.startsWith("https://");
    }

    /** 用正则抽第 1 组；无分组或分组为空时取整个匹配。 */
    private String extractGroup(String text, String regex) {
        try {
            Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(text);
            if (!m.find()) {
                return null;
            }
            return m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : m.group();
        } catch (Exception e) {
            throw new IllegalStateException("play_cfg 正则写法有误：" + regex);
        }
    }

    /* ==================== 搜索：xpath / api ==================== */

    private List<SourceSearchItem> searchByXpath(SourceRule rule, String keyword) {
        String target = buildSearchUrl(rule, keyword);
        String html = fetch(rule, target, formBody(rule, keyword));
        Document doc = Jsoup.parse(html, target);
        String listSel = rule.getSearchList();
        if (isBlank(listSel)) {
            throw new IllegalStateException("规则 " + rule.getName() + " 缺少 search_list 选择器");
        }
        List<SourceSearchItem> items = new ArrayList<>();
        for (Element item : XpathUtil.elements(doc, listSel)) {
            String name = isBlank(rule.getSearchName())
                    ? item.text().trim()
                    : XpathUtil.text(item, rule.getSearchName());
            String link = isBlank(rule.getSearchResult())
                    ? XpathUtil.link(item, ".")
                    : XpathUtil.link(item, rule.getSearchResult());
            if (isBlank(link)) {
                continue;
            }
            items.add(new SourceSearchItem(isBlank(name) ? "(未命名)" : name,
                    SourceUrls.resolve(rule.getBaseUrl(), link)));
        }
        return items;
    }

    private List<SourceSearchItem> searchByApi(SourceRule rule, String keyword) {
        Map<String, String> cfg = parseCfg(rule.getSearchApiCfg());
        String urlTpl = cfg.get("url");
        if (isBlank(urlTpl)) {
            throw new IllegalStateException("规则 " + rule.getName() + " 的 search_api_cfg 缺少 url=");
        }
        String url = urlTpl.replace("@keyword", SourceHttp.encode(keyword));
        String json = fetch(rule, url, formBody(rule, keyword));
        String listKey = cfg.getOrDefault("listKey", "list");
        String nameField = cfg.getOrDefault("nameField", "name");
        String urlField = cfg.getOrDefault("urlField", "url");
        String prefix = cfg.getOrDefault("urlPrefix", "");

        List<SourceSearchItem> items = new ArrayList<>();
        for (Map<String, String> row : JsonLite.objectsInArray(json, listKey)) {
            String name = row.get(nameField);
            String link = row.get(urlField);
            if (isBlank(name) || isBlank(link)) {
                continue;
            }
            items.add(new SourceSearchItem(name.trim(),
                    SourceUrls.resolve(rule.getBaseUrl(), prefix + link.trim())));
        }
        return items;
    }

    /* ==================== 分集：api ==================== */

    /**
     * 分集走 JSON 接口：url 模板里的 {id} 用详情页地址末段替换（如 archive.org 的 identifier），
     * 再按 listKey 取数组、filter 过滤出视频文件。
     * 两段式支持：配了 pre_url 时先抓一次前置接口，用 pre_key/pre_field 取出线路 code
     * （现代站常见：分集接口要带 player_code），取到的值替换 url 模板里的 @pre。
     */
    private List<SourceRoad> chaptersByApi(SourceRule rule, String detailUrl) {
        Map<String, String> cfg = parseCfg(rule.getChapterApiCfg());
        String tpl = cfg.get("url");
        if (isBlank(tpl)) {
            throw new IllegalStateException("规则 " + rule.getName() + " 的 chapter_api_cfg 缺少 url=");
        }
        String id = lastSegment(detailUrl);
        String pre = prefetch(rule, cfg, id);
        String json = fetch(rule, tpl.replace("{id}", id).replace("@pre", pre), null);
        // 苹果CMS 衍生接口（如 Vod/get_detail）把线路和分集塞在对象的 $$$/#/$ 分隔串里
        if ("delimited".equalsIgnoreCase(cfg.get("format"))) {
            String objectKey = cfg.getOrDefault("objectKey", "info");
            String fromField = cfg.getOrDefault("fromField", "vod_play_from");
            String playField = cfg.getOrDefault("urlField", "vod_play_url");
            Map<String, String> obj = JsonLite.objectFields(json, objectKey);
            return Maccms.parseDelimitedRoads(rule.getBaseUrl(),
                    obj.getOrDefault(fromField, ""),
                    obj.getOrDefault(playField, ""));
        }
        String listKey = cfg.getOrDefault("listKey", "list");
        String nameField = cfg.getOrDefault("nameField", "name");
        String urlField = cfg.getOrDefault("urlField", "url");
        String prefix = cfg.getOrDefault("urlPrefix", "").replace("{id}", id);
        String suffix = cfg.getOrDefault("urlSuffix", "");
        String filter = cfg.get("filter");
        boolean stripExt = "1".equals(cfg.get("stripExt"));

        List<String> urls = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Map<String, String> row : JsonLite.objectsInArray(json, listKey)) {
            if (!isBlank(filter) && !matchesFilter(row, filter)) {
                continue;
            }
            String link = row.get(urlField);
            if (isBlank(link)) {
                continue;
            }
            String name = row.get(nameField);
            if (stripExt) {
                name = stripExtension(name);
            }
            urls.add(noSpaces(SourceUrls.resolve(rule.getBaseUrl(), prefix + link.trim() + suffix)));
            names.add(isBlank(name) ? "第" + (names.size() + 1) + "集" : name.trim());
        }
        if (urls.isEmpty()) {
            return List.of();
        }
        return List.of(new SourceRoad(cfg.getOrDefault("roadName", "线路1"), urls, names));
    }

    /**
     * 两段式接口的前置请求：没配 pre_url 时直接返回空串（单段式规则不受影响）。
     * 取不到值时直接报错，而不是带着空参数去请求——否则站方会返回 400，很难定位原因。
     */
    private String prefetch(SourceRule rule, Map<String, String> cfg, String id) {
        String preUrl = cfg.get("pre_url");
        if (isBlank(preUrl)) {
            return "";
        }
        String preKey = cfg.getOrDefault("pre_key", "list");
        String preField = cfg.getOrDefault("pre_field", "url");
        String json = fetch(rule, preUrl.replace("{id}", id), null);
        List<Map<String, String>> rows = JsonLite.objectsInArray(json, preKey);
        if (rows.isEmpty()) {
            throw new IllegalStateException("规则 " + rule.getName()
                    + " 的前置接口没有 " + preKey + " 数组，检查 pre_url / pre_key");
        }
        String value = rows.get(0).get(preField);
        if (isBlank(value)) {
            throw new IllegalStateException("规则 " + rule.getName()
                    + " 的前置接口缺少字段 " + preField + "，检查 pre_field");
        }
        return value.trim();
    }

    /* ==================== 分集：xpath ==================== */

    private List<SourceRoad> parseRoads(SourceRule rule, Document doc, String pageUrl) {
        String roadsSel = rule.getChapterRoads();
        String titleSel = null;
        if (!isBlank(roadsSel) && roadsSel.contains(TITLE_SEP)) {
            int idx = roadsSel.indexOf(TITLE_SEP);
            titleSel = roadsSel.substring(idx + TITLE_SEP.length()).trim();
            roadsSel = roadsSel.substring(0, idx).trim();
        }

        List<Element> roadEls = isBlank(roadsSel) ? List.of(doc) : XpathUtil.elements(doc, roadsSel);
        if (roadEls.isEmpty()) {
            // 线路容器没匹配上时退回整页，避免整条规则直接失败
            roadEls = List.of(doc);
        }
        String episodeSel = rule.getChapterResult();

        List<SourceRoad> roads = new ArrayList<>();
        for (Element roadEl : roadEls) {
            List<String> urls = new ArrayList<>();
            List<String> names = new ArrayList<>();

            if (isBlank(episodeSel)) {
                // 约定：chapter_result 留空时，chapter_roads 选中的就是分集链接本身
                addEpisode(rule, roadEl, pageUrl, urls, names);
            } else {
                for (Element ep : XpathUtil.elements(roadEl, episodeSel)) {
                    addEpisode(rule, ep, pageUrl, urls, names);
                }
            }
            if (urls.isEmpty()) {
                continue;
            }
            String roadName = isBlank(titleSel)
                    ? roadEl.attr("title")
                    : XpathUtil.text(roadEl, titleSel);
            roads.add(new SourceRoad(isBlank(roadName) ? "线路" + (roads.size() + 1) : roadName.trim(),
                    urls, names));
        }
        return roads;
    }

    /** 单个分集元素 → 名称 + 地址（名称取不到时按序号兜底）。 */
    private void addEpisode(SourceRule rule, Element ep, String pageUrl,
                            List<String> urls, List<String> names) {
        String link = XpathUtil.link(ep, ".");
        if (isBlank(link)) {
            return;
        }
        String name = ep.text();
        if (isBlank(name)) {
            name = ep.attr("title");
        }
        urls.add(SourceUrls.resolve(pageUrl, link));
        names.add(isBlank(name) ? "第" + (names.size() + 1) + "集" : name.trim());
    }

    /* ==================== 公共小工具 ==================== */

    /** 抓取：formBody 为 null 走 GET，否则按表单 POST（关键词同时进 URL 与表单体，兼容两种站点）。 */
    private String fetch(SourceRule rule, String url, String formBody) {
        String target = SourceUrls.resolve(rule.getBaseUrl(), url);
        if (formBody == null) {
            return http.get(target, rule, TIMEOUT);
        }
        return http.postForm(target, formBody, rule, TIMEOUT);
    }

    /** 搜索表单体：规则标记 use_post=1 时才有值。 */
    private String formBody(SourceRule rule, String keyword) {
        return isPost(rule) ? "wd=" + SourceHttp.encode(keyword) : null;
    }

    /** 搜索地址：替换 @keyword；没写占位符时按常见约定追加 wd=。 */
    private String buildSearchUrl(SourceRule rule, String keyword) {
        String tpl = rule.getSearchUrl();
        if (isBlank(tpl)) {
            throw new IllegalStateException("规则 " + rule.getName() + " 缺少 search_url 模板");
        }
        String encoded = SourceHttp.encode(keyword);
        if (tpl.contains("@keyword")) {
            return SourceUrls.resolve(rule.getBaseUrl(), tpl.replace("@keyword", encoded));
        }
        char sep = tpl.contains("?") ? '&' : '?';
        return SourceUrls.resolve(rule.getBaseUrl(), tpl + sep + "wd=" + encoded);
    }

    /** 解析 key=value 逐行配置（比引入 JSON 依赖更直观，也方便在数据库里直接改）。 */
    private Map<String, String> parseCfg(String cfg) {
        Map<String, String> map = new HashMap<>();
        if (isBlank(cfg)) {
            return map;
        }
        for (String line : cfg.split("[\\r\\n;]")) {
            String s = line.trim();
            int eq = s.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            map.put(s.substring(0, eq).trim(), s.substring(eq + 1).trim());
        }
        return map;
    }

    private String mode(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim().toLowerCase();
    }

    /** 取 URL 末段（去掉查询串与尾斜杠），用作 {id} 占位值。 */
    private String lastSegment(String url) {
        String u = url.split("\\?")[0];
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        int idx = u.lastIndexOf('/');
        return idx >= 0 ? u.substring(idx + 1) : u;
    }

    /** filter 写法 field:value，按「字段值包含 value」过滤（不区分大小写）。 */
    private boolean matchesFilter(Map<String, String> row, String filter) {
        int sep = filter.indexOf(':');
        if (sep <= 0) {
            return true;
        }
        String field = filter.substring(0, sep).trim();
        String value = filter.substring(sep + 1).trim().toLowerCase();
        String actual = row.get(field);
        return actual != null && actual.toLowerCase().contains(value);
    }

    private String stripExtension(String name) {
        if (name == null) {
            return null;
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** 文件名里的空格要编码，否则下游 URI.create 会拒绝。 */
    private String noSpaces(String url) {
        return url == null ? null : url.replace(" ", "%20");
    }

    private boolean isPost(SourceRule rule) {
        return rule.getUsePost() != null && rule.getUsePost() == 1;
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
