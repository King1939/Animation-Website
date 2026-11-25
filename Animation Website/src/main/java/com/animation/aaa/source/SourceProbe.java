package com.animation.aaa.source;

import com.animation.aaa.model.ProbeReport;
import com.animation.aaa.model.ProbeReport.Endpoint;
import com.animation.aaa.model.ProbeReport.MaccmsProbe;
import com.animation.aaa.model.ProbeReport.PageProbe;
import com.animation.aaa.model.ProbeReport.PlayProbe;
import com.animation.aaa.model.ProbeReport.Selector;
import com.animation.aaa.model.SourceRule;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 站点接入探测器：给一个站点地址，自动判断「能不能接、该用哪种模式接、规则怎么填」。
 * 之所以要有它：每接一个动漫站都要人肉翻网页源码写 XPath，成本高到只能接一两个，
 * 源的数量就是这么被卡住的。本类把这一步变成一次调用。
 * 探四段（对应 A/B/C 三档）：
 *   1. 采集接口：试苹果CMS 常见路径的 ac=list，能返回影片列表就是 B 档，零选择器
 *   2. 搜索页：抓页面后按「重复出现的链接容器」聚类，产出候选列表选择器
 *   3. 详情页：从第一条搜索结果跟进，同样聚类出分集选择器
 *   4. 播放页：扫直链 / iframe / 混淆脚本线索，判定 A 档可直取还是 C 档需要无头浏览器
 * 探测只读不写库：结论放进 ProbeReport.draftRule，确认后自己写 SQL 入库。
 * 网络走 SourceHttp，与正式抓取共用同一条代理链路，避免「探测能通、线上不通」。
 * 方法：
 *   probe：主流程，返回完整报告（首页不可达时只填 reachable/error）
 *   probeMaccms / probeSearch / probePlay：四段探测
 *   clusterLinks：把页面里的重复链接容器聚成候选 XPath
 */
@Slf4j
@Component
public class SourceProbe {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    /** 单站探测总预算：慢站单页就要 8 秒，不设上限的话批量探测会被一个站拖死 */
    private static final long BUDGET_MS = 25_000;
    /** 批量并发数：源站多在同一批 CDN 上，再高容易一起被限流 */
    private static final int BATCH_CONCURRENCY = 4;
    /** 单次批量上限，防止一次贴进来上百个域名把服务压住 */
    private static final int MAX_BATCH = 30;
    /** 候选选择器最多给 6 个，多了反而不好选 */
    private static final int MAX_CANDIDATES = 6;
    /** 少于 3 个同类链接不算列表（多半是导航/推荐位） */
    private static final int MIN_GROUP = 3;
    /** 超过 200 个多半选到了 body 级别，不可用 */
    private static final int MAX_GROUP = 200;
    /** 同一容器里链接的路径形态要足够集中，用来剔掉导航栏 */
    private static final double SAME_SHAPE_RATIO = 0.6;

    /** 苹果CMS V10 采集接口的常见挂载路径 */
    private static final List<String> MACCMS_PATHS = List.of(
            "/api.php/provide/vod/",
            "/api.php/provide/vod",
            "/api.php/provide/vod/at/json/");

    /** 搜索入口的常见形态，@k 为关键词占位；只留命中率最高的四个，少一个模板就少一个来回 */
    private static final List<String> SEARCH_TEMPLATES = List.of(
            "search.html?wd=@k",
            "index.php/vod/search.html?wd=@k",
            "vodsearch/-------------.html?wd=@k",
            "search.php?searchword=@k");

    /** 布局/工具类，写进选择器只会让规则更难读，也容易误伤 */
    private static final Set<String> NOISE_CLASSES = Set.of(
            "row", "col", "container", "container-fluid", "clearfix", "active", "show",
            "hidden", "d-none", "d-flex", "lazyload", "lozad", "text-center", "text-white");

    private final SourceHttp http;
    /**
     * 单站探测的时间预算（绝对时间戳）。批量探测会并发跑多个站，
     * 用 ThreadLocal 让各线程各自计时，不用把 deadline 一路传参下去。
     */
    private final ThreadLocal<Long> deadline = ThreadLocal.withInitial(() -> Long.MAX_VALUE);
    private final ExecutorService pool;

    public SourceProbe(SourceHttp http) {
        this.http = http;
        AtomicInteger seq = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(BATCH_CONCURRENCY, r -> {
            Thread t = new Thread(r, "source-probe-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /* ==================== 主流程 ==================== */

    /** 单站探测入口：负责设/清时间预算，并统一补上 usable 与耗时 */
    public ProbeReport probe(String siteInput, String keyword) {
        long start = System.currentTimeMillis();
        deadline.set(start + BUDGET_MS);
        ProbeReport report;
        try {
            report = doProbe(siteInput, keyword);
        } finally {
            deadline.remove();
        }
        report.setUsable(usableOf(report));
        report.setElapsedMs(System.currentTimeMillis() - start);
        log.info("站点探测 {} usable={} {}ms {}", report.getSiteUrl(),
                report.isUsable(), report.getElapsedMs(), report.getVerdict());
        return report;
    }

    /**
     * 批量探测：并发跑多个站，结果按「能用优先、快的在前」排序。
     * 单个站异常不影响其它站，异常会被包成一份带 error 的报告返回。
     */
    public List<ProbeReport> probeBatch(List<String> sites, String keyword) {
        if (sites == null || sites.isEmpty()) {
            return List.of();
        }
        List<String> targets = sites.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .distinct()
                .limit(MAX_BATCH)
                .toList();
        List<CompletableFuture<ProbeReport>> futures = new ArrayList<>();
        for (String target : targets) {
            futures.add(CompletableFuture.supplyAsync(() -> probe(target, keyword), pool));
        }
        List<ProbeReport> out = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            try {
                out.add(futures.get(i).get(BUDGET_MS + 20_000, TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                ProbeReport failed = new ProbeReport();
                failed.setSiteUrl(targets.get(i));
                failed.setError("探测异常：" + e.getMessage());
                failed.setNotes(new ArrayList<>());
                out.add(failed);
            }
        }
        out.sort((a, b) -> {
            if (a.isUsable() != b.isUsable()) {
                return a.isUsable() ? -1 : 1;
            }
            return Long.compare(a.getElapsedMs(), b.getElapsedMs());
        });
        return out;
    }

    private ProbeReport doProbe(String siteInput, String keyword) {
        ProbeReport report = new ProbeReport();
        List<String> notes = new ArrayList<>();
        report.setNotes(notes);

        String root = siteRoot(siteInput);
        report.setSiteUrl(root);
        if (root == null) {
            report.setError("站点地址无法识别，示例：https://example.com");
            return report;
        }

        long homeStart = System.currentTimeMillis();
        String homeHtml = tryGet(root, root);
        long homeMs = System.currentTimeMillis() - homeStart;
        report.setReachable(homeHtml != null);
        if (homeHtml == null) {
            report.setError("首页打不开：域名失效、需要代理，或站点做了人机校验");
            notes.add("先用浏览器确认能正常打开；需要代理时在 application.yml 配 anime.source.proxy-host/proxy-port");
            return report;
        }
        if (homeMs > 5000) {
            notes.add("首页耗时 " + homeMs + " ms：站点响应偏慢，而单规则搜索超时是 9 秒，"
                    + "很可能出现「站点其实正常、但每次搜索都超时」的情况");
        }
        if (looksLikeSpa(homeHtml)) {
            notes.add("首页是前端渲染的空壳（HTML 里没有番剧内容）：XPath 规则对这类站完全无效，"
                    + "不是选择器写错，而是页面里根本没有 HTML。应改用 search_mode=api + api_headers，"
                    + "先用浏览器 F12 的 Network 面板找 XHR 接口（这类站的接口往往还要求 X-App-Name 之类的自定义头）");
        }

        // 关键词缺省时从首页取第一个番剧链接的标题，做到「只给地址也能跑完整链路」
        String kw = keyword == null || keyword.isBlank() ? guessKeyword(homeHtml, root) : keyword.trim();
        if (kw == null) {
            notes.add("没能从首页推断关键词，请手动传 keyword 再探一次");
            kw = "番剧";
        }
        notes.add("探测关键词：" + kw);

        report.setMaccms(probeMaccms(root, notes));
        report.setSearch(probeSearch(root, kw, notes));

        PageProbe search = report.getSearch();
        if (search != null) {
            report.setDetail(probeDetail(root, search.getFirstLinks(), notes));
        }

        String playUrl = firstLinkOf(report.getDetail());
        if (playUrl != null) {
            report.setPlay(probePlay(root, playUrl, notes));
        }

        report.setVerdict(verdictOf(report));
        report.setDraftRule(draftRuleOf(report, root, kw));
        return report;
    }

    /* ==================== 1. 苹果CMS 采集接口 ==================== */

    private MaccmsProbe probeMaccms(String root, List<String> notes) {
        MaccmsProbe probe = new MaccmsProbe();
        List<Endpoint> tried = new ArrayList<>();
        probe.setTried(tried);

        for (String path : MACCMS_PATHS) {
            String api = root + path.substring(1);
            String url = api + "?ac=list&pg=1";
            Endpoint ep = new Endpoint();
            ep.setUrl(url);
            try {
                String body = tryGet(url, root);
                int n = body == null ? 0 : JsonLite.objectsInArray(body, "list").size();
                ep.setSampleCount(n);
                ep.setOk(n > 0);
                ep.setMessage(n > 0 ? "返回 " + n + " 条影片，采集接口可用"
                        : "能访问但不是苹果CMS列表响应（未解析到 list 数组）");
                if (n > 0 && probe.getUsable() == null) {
                    probe.setUsable(api);
                }
            } catch (Exception e) {
                ep.setMessage("不可用：" + brief(e.getMessage()));
            }
            tried.add(ep);
            if (ep.isOk()) {
                break;
            }
        }

        if (probe.getUsable() != null) {
            notes.add("命中采集接口，优先用 maccms 模式：一个接口覆盖全站影片，且不用维护任何选择器");
        } else {
            notes.add("没有暴露采集接口，只能走网页解析（XPath），站点改版时要回来重新探测");
        }
        return probe;
    }

    /* ==================== 2. 搜索页 ==================== */

    private PageProbe probeSearch(String root, String keyword, List<String> notes) {
        String encoded = SourceHttp.encode(keyword);
        for (String tpl : SEARCH_TEMPLATES) {
            String url = root + tpl.replace("@k", encoded);
            String html = tryGet(url, root);
            if (html == null) {
                continue;
            }
            Document doc = Jsoup.parse(html, url);
            List<Selector> candidates = clusterLinks(doc, url, LinkKind.DETAIL, keyword);
            if (candidates.isEmpty()) {
                continue;
            }
            PageProbe page = new PageProbe();
            page.setUrl(url);
            page.setHtmlBytes(html.length());
            page.setCandidates(candidates);
            page.setPick(candidates.get(0).getXpath());
            page.setFirstLinks(linksOf(doc, url, candidates.get(0).getXpath(), 5));
            return page;
        }
        notes.add("常见搜索路径都没命中：搜索可能由 JS 发起，或路径特殊，需要手填 search_url");
        return null;
    }

    /**
     * 从首页的番剧链接标题里推断一个能搜到东西的关键词，让探测可以「只给域名」就跑通全链路。
     * 首页列表标题常带「更新至第3集」之类的尾巴，按空格截到第一段就够用了。
     */
    private String guessKeyword(String homeHtml, String baseUrl) {
        Document doc = Jsoup.parse(homeHtml, baseUrl);
        for (Selector s : clusterLinks(doc, baseUrl, LinkKind.DETAIL, null)) {
            String k = cleanKeyword(s.getSample());
            if (k != null) {
                return k;
            }
        }
        return null;
    }

    private static String cleanKeyword(String sample) {
        if (sample == null) {
            return null;
        }
        String k = sample.replace("…", "").trim();
        int sp = k.indexOf(' ');
        if (sp > 1) {
            k = k.substring(0, sp);
        }
        k = k.trim();
        return k.length() >= 2 ? k : null;
    }

    /**
     * 判断首页是不是前端渲染的空壳（Vue/React/Next 之类）。
     * 特征：体积很小、有挂载点容器或 module 入口，且几乎没有可抓的详情链接。
     */
    private static boolean looksLikeSpa(String html) {
        if (html == null || html.length() > 8000) {
            return false;
        }
        boolean hasMount = html.contains("id=\"root\"") || html.contains("id=\"app\"")
                || html.contains("__NEXT_DATA__") || html.contains("type=\"module\"");
        return hasMount && !html.contains("anime-card");
    }

    /* ==================== 3. 详情页 ==================== */

    /**
     * 详情页探测：搜索页的聚类可能选到分类页/专题页，所以从前两个候选里挑一个能聚出播放链接的。
     * 只试两个是因为慢站每多抓一页就要好几秒，再多就不值得了。
     */
    private PageProbe probeDetail(String root, List<String> detailUrls, List<String> notes) {
        if (detailUrls == null || detailUrls.isEmpty()) {
            notes.add("搜索没有给出可用详情页，跳过分集探测");
            return null;
        }
        int tried = 0;
        for (String detailUrl : detailUrls) {
            if (tried++ >= 2) {
                break;
            }
            String html = tryGet(detailUrl, root);
            if (html == null) {
                continue;
            }
            Document doc = Jsoup.parse(html, detailUrl);
            List<Selector> candidates = clusterLinks(doc, detailUrl, LinkKind.PLAY, null);
            if (candidates.isEmpty()) {
                continue;
            }
            PageProbe page = new PageProbe();
            page.setUrl(detailUrl);
            page.setHtmlBytes(html.length());
            page.setCandidates(candidates);
            page.setPick(candidates.get(0).getXpath());
            page.setFirstLinks(linksOf(doc, detailUrl, candidates.get(0).getXpath(), 5));
            return page;
        }
        notes.add("详情页里没找到成片的播放链接：分集可能是 JS 动态渲染，属 C 档");
        return null;
    }

    /* ==================== 4. 播放页 ==================== */

    private PlayProbe probePlay(String root, String playUrl, List<String> notes) {
        PlayProbe play = new PlayProbe();
        play.setUrl(playUrl);
        List<String> directs = new ArrayList<>();
        List<String> iframes = new ArrayList<>();
        List<String> hints = new ArrayList<>();

        String html = tryGet(playUrl, root);
        if (html == null) {
            play.setDirectLinks(directs);
            play.setIframes(iframes);
            play.setHints(hints);
            play.setVerdict("播放页打不开，无法判断档位");
            return play;
        }

        String found = DirectLink.find(html, playUrl, null);
        if (found != null) {
            directs.add(found);
        }

        Document doc = Jsoup.parse(html, playUrl);
        for (Element frame : doc.select("iframe[src]")) {
            String src = frame.attr("src").trim();
            if (src.isEmpty() || src.toLowerCase(Locale.ROOT).startsWith("javascript")) {
                continue;
            }
            iframes.add(SourceUrls.resolve(playUrl, src));
        }
        // 老站的播放器常内嵌一层 iframe，直链在子页里
        if (directs.isEmpty() && !iframes.isEmpty()) {
            String sub = tryGet(iframes.get(0), root);
            String inner = sub == null ? null : DirectLink.find(sub, iframes.get(0), null);
            if (inner != null) {
                directs.add(inner);
                notes.add("直链出现在 iframe 子页里：规则里 match_video_url 需要匹配子页内容，或先解析 iframe 地址");
            }
        }

        hints.addAll(analyzeHints(html));
        play.setDirectLinks(directs);
        play.setIframes(iframes);
        play.setHints(hints);
        play.setVerdict(playVerdict(directs, iframes, hints));
        return play;
    }

    private String playVerdict(List<String> directs, List<String> iframes, List<String> hints) {
        if (!directs.isEmpty()) {
            return "A 档：页面里能直接抽到 m3u8/mp4，配 match_video_url 正则即可";
        }
        if (!hints.isEmpty()) {
            return "C 档：播放地址由 JS 生成或加密，XPath/正则拿不到，需要无头浏览器拦网络请求";
        }
        if (!iframes.isEmpty()) {
            return "无法判定：只有 iframe 且子页也没抽到直链，需人工看一眼 iframe 地址";
        }
        return "未发现直链线索：可能要求登录/Referer，或该站已失效";
    }

    /** 播放页里的加密/动态线索，用来区分「改规则能解决」和「必须上无头浏览器」 */
    private List<String> analyzeHints(String html) {
        List<String> hints = new ArrayList<>();
        String h = html.toLowerCase(Locale.ROOT);
        if (h.contains("player_aaaa")) {
            hints.add("含 player_aaaa（苹果CMS 播放器配置）：直链在 JSON 里，注意斜杠被转义成 \\/");
        }
        if (h.contains("eval(") || h.contains("unescape(") || h.contains("fromcharcode")) {
            hints.add("含 eval/unescape 混淆脚本：需要执行 JS 才能还原地址");
        }
        if (h.contains("atob(") || h.contains("base64")) {
            hints.add("含 base64 解码：地址需要先解码");
        }
        if (h.contains("player.php") || (h.contains("//api") && h.contains("encrypt"))) {
            hints.add("引用了加密播放器接口：真正分片地址由接口下发");
        }
        return hints;
    }

    /* ==================== 链接聚类 ==================== */

    private enum LinkKind { DETAIL, PLAY }

    /** 一个候选容器及其下命中的链接 */
    private static final class Group {
        final Element container;
        final List<Element> items = new ArrayList<>();
        /** 容器全文含关键词的个数（搜索页区分结果列表与导航栏的关键） */
        int keywordHits;

        Group(Element container) {
            this.container = container;
        }
    }

    /**
     * 把页面里「重复出现的链接容器」聚成候选选择器。
     * 思路：目标链接 → 上溯到同级兄弟 >= 2 的容器 → 按容器签名分组 → 按命中数与路径一致性打分。
     * keyword 不为空时（搜索页）优先选「文本命中关键词」的组：导航栏的链接路径同样同构，
     * 光看路径和数量会把 nav-item 误判成结果列表，而搜索结果一定含用户搜的那个名字。
     */
    private List<Selector> clusterLinks(Document doc, String baseUrl, LinkKind kind, String keyword) {
        Map<String, Group> groups = new LinkedHashMap<>();
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("href").trim();
            if (!looksLike(kind, href)) {
                continue;
            }
            Element container = containerOf(a);
            if (container == null) {
                continue;
            }
            groups.computeIfAbsent(signatureOf(container), k -> new Group(container)).items.add(a);
        }

        List<Selector> out = new ArrayList<>();
        for (Group g : groups.values()) {
            if (g.items.size() < MIN_GROUP || g.items.size() > MAX_GROUP) {
                continue;
            }
            if (!samePathShape(g)) {
                continue;
            }
            g.keywordHits = keywordHits(g, keyword);
            Selector s = new Selector();
            s.setXpath(toXpath(g.container));
            s.setCount(g.items.size());
            s.setKeywordHits(g.keywordHits);
            s.setSample(cleanText(g.items.get(0)));
            s.setSampleLink(SourceUrls.resolve(baseUrl, g.items.get(0).attr("href")));
            out.add(s);
        }
        // 关键词命中 > 带 class 的容器 > 命中数量
        out.sort((x, y) -> {
            if (x.getKeywordHits() != y.getKeywordHits()) {
                return y.getKeywordHits() - x.getKeywordHits();
            }
            int xc = x.getXpath().contains("[") ? 0 : 1;
            int yc = y.getXpath().contains("[") ? 0 : 1;
            return xc != yc ? xc - yc : y.getCount() - x.getCount();
        });
        return out.size() > MAX_CANDIDATES ? new ArrayList<>(out.subList(0, MAX_CANDIDATES)) : out;
    }

    /** 容器里有多少个链接的文本带关键词：只要命中一两个就足以把它排在导航栏前面 */
    private static int keywordHits(Group g, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return 0;
        }
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        int hits = 0;
        for (Element a : g.items) {
            String t = (a.text() + " " + a.attr("title")).toLowerCase(Locale.ROOT);
            if (t.contains(kw)) {
                hits++;
            }
        }
        return hits;
    }

    /** 粗判链接形态：详情页 / 播放页 */
    private static boolean looksLike(LinkKind kind, String href) {
        String h = href.toLowerCase(Locale.ROOT);
        if (h.isEmpty() || h.startsWith("#") || h.startsWith("javascript:") || h.startsWith("mailto:")) {
            return false;
        }
        if (kind == LinkKind.PLAY) {
            return h.contains("/play/") || h.contains("/vodplay/") || h.contains("/vod-play/")
                    || h.contains("play-") || h.contains("-play-")
                    || h.matches(".*/\\d+-\\d+-\\d+\\.html.*");
        }
        if (h.contains("/play")) {
            return false;
        }
        return h.contains("/detail/") || h.contains("/vod/") || h.contains("/anime/")
                || h.contains("/subject/") || h.contains("/info/") || h.contains("/subject/")
                || h.matches(".*/\\d+/?$") || h.endsWith(".html");
    }

    /** 从链接上溯找「列表项」容器：同级存在 2 个以上同类兄弟的那个元素。 */
    private static Element containerOf(Element a) {
        Element el = a.parent();
        for (int i = 0; i < 3 && el != null; i++) {
            int siblings = siblingCount(el);
            if (siblings >= 2) {
                return el;
            }
            if (siblings == 0) {
                break;
            }
            el = el.parent();
        }
        return a.parent();
    }

    private static int siblingCount(Element el) {
        Element parent = el.parent();
        if (parent == null) {
            return 0;
        }
        int n = 0;
        for (Element s : parent.children()) {
            if (!s.tagName().equals(el.tagName())) {
                continue;
            }
            if (el.classNames().isEmpty() || !Collections.disjoint(s.classNames(), el.classNames())) {
                n++;
            }
        }
        return n;
    }

    private static String signatureOf(Element el) {
        String tag = el.tagName();
        List<String> cls = classesOf(el);
        return cls.isEmpty() ? tag : tag + "." + String.join(".", cls);
    }

    /** 取容器的语义 class，剔除布局工具类，最多两个足够定位 */
    private static List<String> classesOf(Element el) {
        List<String> out = new ArrayList<>();
        for (String c : el.classNames()) {
            String lc = c.toLowerCase(Locale.ROOT);
            if (lc.isBlank() || NOISE_CLASSES.contains(lc)) {
                continue;
            }
            if (lc.startsWith("col-") || lc.startsWith("mb-") || lc.startsWith("mt-")
                    || lc.startsWith("text-") || lc.startsWith("d-")
                    || lc.startsWith("p-") || lc.startsWith("m-")) {
                continue;
            }
            out.add(c);
            if (out.size() >= 2) {
                break;
            }
        }
        return out;
    }

    private static String toXpath(Element el) {
        String tag = el.tagName();
        List<String> cls = classesOf(el);
        if (cls.isEmpty()) {
            return "//" + tag;
        }
        StringBuilder sb = new StringBuilder("//").append(tag);
        for (String c : cls) {
            sb.append("[contains(@class,\"").append(c).append("\")]");
        }
        return sb.toString();
    }

    /** 同一容器里的链接路径形态要集中：导航栏（/anime、/movie、/rank）会被这条过滤掉 */
    private static boolean samePathShape(Group g) {
        Map<String, Integer> counter = new LinkedHashMap<>();
        for (Element a : g.items) {
            counter.merge(pathShape(a.attr("href")), 1, Integer::sum);
        }
        int max = counter.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        return max >= g.items.size() * SAME_SHAPE_RATIO;
    }

    /** 路径形态：/anime/detail/123.html → /anime/detail，遇到数字段就截断 */
    private static String pathShape(String href) {
        String[] seg = href.split("[?#]")[0].split("/");
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String s : seg) {
            if (s.isBlank() || s.matches("\\d+.*")) {
                break;
            }
            sb.append('/').append(s);
            if (++n >= 2) {
                break;
            }
        }
        return sb.isEmpty() ? "/" : sb.toString();
    }

    /** 按选择器取出前几个链接（resolve 成绝对地址），供人工核对聚类是否正确 */
    private List<String> linksOf(Document doc, String baseUrl, String xpath, int limit) {
        List<String> out = new ArrayList<>();
        for (Element el : XpathUtil.elements(doc, xpath)) {
            // 容器本身通常不是 a（如 div.anime-card / li），要往下取第一个链接
            String href = XpathUtil.link(el, ".//a");
            if (href == null || href.isBlank()) {
                continue;
            }
            out.add(SourceUrls.resolve(baseUrl, href));
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    private static String firstLinkOf(PageProbe page) {
        if (page == null || page.getFirstLinks() == null || page.getFirstLinks().isEmpty()) {
            return null;
        }
        return page.getFirstLinks().get(0);
    }

    /* ==================== 结论与草稿规则 ==================== */

    private String verdictOf(ProbeReport report) {
        if (report.getMaccms() != null && report.getMaccms().getUsable() != null) {
            return "B 档（最推荐）：暴露苹果CMS采集接口，一次接入覆盖全站影片，无需维护选择器";
        }
        boolean hasDirect = report.getPlay() != null && !report.getPlay().getDirectLinks().isEmpty();
        boolean hasHint = report.getPlay() != null && !report.getPlay().getHints().isEmpty();
        if (report.getSearch() != null && report.getDetail() != null && hasDirect) {
            return "A 档：搜索/分集/播放页都能解析，按草稿微调选择器即可接入";
        }
        if (hasHint) {
            return "C 档：播放地址由 JS 生成，XPath 规则解决不了，需要无头浏览器（Playwright）";
        }
        if (report.getSearch() == null) {
            return "接不了（当前能力）：搜索入口没找到，可能需要先在配置里手填 search_url 再试";
        }
        return "需人工确认：部分环节没自动识别，看 notes 与候选选择器";
    }

    /** 生成可直接保存的规则草稿；选择器给出的是「最可能的」而非保证正确，报告里已带样例供核对 */
    private SourceRule draftRuleOf(ProbeReport report, String root, String keyword) {
        SourceRule rule = new SourceRule();
        rule.setName(hostOf(root));
        rule.setBaseUrl(root);
        rule.setUsePost(0);
        rule.setEnabled(1);
        rule.setWeight(0);
        rule.setSearchMode("xpath");
        rule.setChapterMode("xpath");

        MaccmsProbe mac = report.getMaccms();
        if (mac != null && mac.getUsable() != null) {
            rule.setSearchMode("maccms");
            // 分集靠 Maccms.search 返回的 maccms://id 标记回查，与 chapter_mode 无关，保持默认值即可
            rule.setChapterMode("xpath");
            rule.setMacCmsApi(mac.getUsable());
            return rule;
        }

        PageProbe search = report.getSearch();
        if (search != null) {
            String tpl = search.getUrl().replace(SourceHttp.encode(keyword), "@keyword");
            rule.setSearchUrl(tpl);
            rule.setSearchList(search.getPick());
            rule.setSearchName(".//a");
            rule.setSearchResult(".//a/@href");
        }
        PageProbe detail = report.getDetail();
        if (detail != null) {
            rule.setChapterRoads(detail.getPick());
            rule.setChapterResult(".//a");
        }
        PlayProbe play = report.getPlay();
        if (play != null && !play.getDirectLinks().isEmpty()) {
            rule.setMatchVideoUrl("\"url\"\\s*:\\s*\"(https?://[^\"]+?\\.m3u8[^\"]*)\"");
        }
        return rule;
    }

    /* ==================== 小工具 ==================== */

    /** 探测阶段没有正式规则，用站点根地址当 Referer，其余头走 SourceHttp 默认值 */
    private SourceRule referer(String root) {
        SourceRule rule = new SourceRule();
        rule.setBaseUrl(root);
        return rule;
    }

    /** 带预算限制的 GET：剩余时间不够或已超预算就返回 null，让探测尽快收尾而不是干等 */
    private String tryGet(String url, String root) {
        long left = deadline.get() - System.currentTimeMillis();
        if (left <= 0) {
            return null;
        }
        long timeoutMs = Math.min(TIMEOUT.toMillis(), left);
        try {
            return http.get(url, referer(root), Duration.ofMillis(timeoutMs));
        } catch (Exception e) {
            return null;
        }
    }

    /** 站点根地址：只保留 scheme + host，去掉用户可能粘进来的具体页面路径 */
    private static String siteRoot(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String u = input.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://" + u;
        }
        try {
            var uri = SourceHttp.toUri(u);
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return null;
            }
            return (uri.getScheme() == null ? "https" : uri.getScheme()) + "://" + host + "/";
        } catch (Exception e) {
            return null;
        }
    }

    private static String hostOf(String root) {
        try {
            return SourceHttp.toUri(root).getHost();
        } catch (Exception e) {
            return "未命名源";
        }
    }

    private static String cleanText(Element el) {
        String t = el.text() == null ? "" : el.text().trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) {
            t = el.attr("title").trim();
        }
        return t.length() > 60 ? t.substring(0, 60) + "…" : t;
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "未知错误";
        }
        return msg.length() > 120 ? msg.substring(0, 120) + "…" : msg;
    }

    /** 能用 = 有采集接口（B 档）或能抽到直链（A 档）；C 档只有线索没有直链，算不能用 */
    private static boolean usableOf(ProbeReport report) {
        if (report.getMaccms() != null && report.getMaccms().getUsable() != null) {
            return true;
        }
        return report.getPlay() != null && !report.getPlay().getDirectLinks().isEmpty();
    }

    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
    }
}
