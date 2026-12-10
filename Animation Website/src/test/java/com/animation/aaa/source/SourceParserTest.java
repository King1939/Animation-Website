package com.animation.aaa.source;

import com.animation.aaa.model.SourceRoad;
import com.animation.aaa.model.SourceRule;
import com.animation.aaa.model.SourceSearchItem;
import com.sun.net.httpserver.HttpServer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 解析层单元测试：不依赖数据库与外部网络，用固定 HTML / JSON 验证选择器约定。
 * 覆盖：XPath 取值（文本/属性/相对路径）、直链正则、maccms JSON 读取、URL 归一、代理签名。
 */
class SourceParserTest {

    private static final String SEARCH_HTML = """
            <div class="list">
              <div class="item"><a href="/mock/detail.html"><h3>示例番剧 第一季</h3></a></div>
            </div>
            """;

    private static final String DETAIL_HTML = """
            <div class="road"><h3>线路一</h3>
              <a href="/mock/ep1.html">第01集</a>
              <a href="/mock/ep2.html">第02集</a>
            </div>
            """;

    @Test
    void xpathPicksListNameAndLink() {
        Document doc = Jsoup.parse(SEARCH_HTML, "http://localhost:8080/mock/search.html");

        List<Element> items = XpathUtil.elements(doc, "//div[@class='list']/div[@class='item']");
        assertEquals(1, items.size());

        Element item = items.get(0);
        assertEquals("示例番剧 第一季", XpathUtil.text(item, "./a/h3"));
        assertEquals("/mock/detail.html", XpathUtil.value(item, "./a/@href"));
        assertEquals("/mock/detail.html", XpathUtil.link(item, "./a"));
    }

    @Test
    void xpathPicksRoadTitleAndEpisodes() {
        Document doc = Jsoup.parse(DETAIL_HTML, "http://localhost:8080/mock/detail.html");
        List<Element> roads = XpathUtil.elements(doc, "//div[@class='road']");
        assertEquals(1, roads.size());

        Element road = roads.get(0);
        assertEquals("线路一", XpathUtil.text(road, "./h3"));
        assertEquals(2, XpathUtil.elements(road, "./a").size());
    }

    @Test
    void directLinkFindsQuotedM3u8() {
        String html = "<script>var playerUrl = \"https://cdn.example.com/hls/index.m3u8?sign=1\";</script>";
        assertEquals("https://cdn.example.com/hls/index.m3u8?sign=1",
                DirectLink.find(html, "https://cdn.example.com/play/1", null));
    }

    /** 苹果CMS 的 player_aaaa 是 JSON，斜杠被转义成 \/，抽出来必须还原成正常 URL。 */
    @Test
    void directLinkUnescapesJsonSlashes() {
        String html = "<script>player_aaaa={\"encrypt\":0,\"url\":\"https:\\/\\/svip.example.com\\/2024\\/index.m3u8\"};</script>";
        String expect = "https://svip.example.com/2024/index.m3u8";
        // 规则里的 match_video_url 写法
        assertEquals(expect, DirectLink.find(html, "https://site.com/play/1-1-1.html",
                "\"url\":\"(https[^\"]+?\\.m3u8[^\"]*)\""));
        // 不写正则时内置规则也要能吃下转义形式
        assertEquals(expect, DirectLink.find(html, "https://site.com/play/1-1-1.html", null));
    }

    /** 中文路径在 player_aaaa 里被写成 \u7b2c001\u96c6，不还原就抽出一个带反斜杠的假地址。 */
    @Test
    void directLinkUnescapesJsonUnicodeInPath() {
        String html = "<script>player_aaaa={\"encrypt\":0,\"url\":"
                + "\"https:\\/\\/c1.example.com\\/video\\/haizeiwang\\/\\u7b2c001\\u96c6\\/index.m3u8\"};</script>";
        String expect = "https://c1.example.com/video/haizeiwang/第001集/index.m3u8";
        assertEquals(expect, DirectLink.find(html, "https://site.com/jycplay/1-1-1/",
                "\"url\":\"(https[^\"]+?\\.m3u8[^\"]*)\""));
        assertEquals(expect, DirectLink.find(html, "https://site.com/jycplay/1-1-1/", null));
    }

    @Test
    void directLinkSupportsCustomRegex() {
        String html = "<div data-src=\"//cdn.example.com/a/b/index.m3u8\"></div>";
        assertEquals("https://cdn.example.com/a/b/index.m3u8",
                DirectLink.find(html, "https://cdn.example.com/", "data-src=\"([^\"]+)\""));
    }

    @Test
    void jsonLiteReadsMaccmsList() {
        String json = """
                {"code":1,"list":[{"vod_id":1001,"vod_name":"示例番剧","vod_play_from":"线路一$$$线路二",
                "vod_play_url":"第01集$https://cdn.example.com/1.m3u8#第02集$https://cdn.example.com/2.m3u8"}]}
                """;
        List<Map<String, String>> rows = JsonLite.objectsInArray(json, "list");
        assertEquals(1, rows.size());
        assertEquals("示例番剧", rows.get(0).get("vod_name"));
        assertTrue(rows.get(0).get("vod_play_url").contains("#第02集$"));
    }

    /** 线路名对不上分组数时别再拿整串当名字（cht,chs 这种按语言写的写法）。 */
    @Test
    void maccmsSplitsCommaRoadNames() {
        assertEquals(List.of("线路一", "线路二"),
                List.of(Maccms.roadNames("线路一$$$线路二", 2)));
        assertEquals(List.of("cht", "chs"), List.of(Maccms.roadNames("cht,chs", 2)));
        // 分组数与逗号数都对不上时保留原写法，至少不会把名字切丢
        assertEquals(List.of("chs"), List.of(Maccms.roadNames("chs", 3)));
    }

    @Test
    void urlsResolveRelativeForms() {
        assertEquals("https://site.com/a/b.jpg", SourceUrls.resolve("https://site.com/a/c.html", "b.jpg"));
        assertEquals("https://site.com/x/y.html", SourceUrls.resolve("https://site.com/", "/x/y.html"));
        assertEquals("https://other.com/z.mp4", SourceUrls.resolve("https://site.com/", "//other.com/z.mp4"));
        assertEquals("m3u8", SourceUrls.formatOf("https://site.com/a/index.m3u8?x=1"));
        assertTrue(SourceUrls.isMediaUrl("https://site.com/a.mp4"));
        assertFalse(SourceUrls.isMediaUrl("https://site.com/a.html"));
    }

    /** 规则里从浏览器复制来的地址常带空格/中文，必须转义而不能直接报错。 */
    @Test
    void httpUrlEscapesSpacesAndChinese() {
        assertEquals("https://site.com/s?q=a%20b&x=1",
                SourceHttp.escapeIllegal("https://site.com/s?q=a b&x=1"));
        assertTrue(SourceHttp.escapeIllegal("https://site.com/s?q=番剧").contains("%E7%95%AA"));
        // 已转义过的地址不能被二次转义
        assertEquals("https://site.com/a%20b.mp4", SourceHttp.escapeIllegal("https://site.com/a%20b.mp4"));
        assertEquals("https://site.com/s?q=a%20b", SourceHttp.toUri("https://site.com/s?q=a b").toString());
    }

    /** 有些 nginx 不看 Accept-Encoding 就回 gzip，不解压会拿到一团乱码（解析结果全空）。 */
    @Test
    void httpDecompressesGzipBody() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(buf)) {
                gz.write("<title>压缩过的页面</title>".getBytes(StandardCharsets.UTF_8));
            }
            byte[] body = buf.toByteArray();
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.getResponseHeaders().add("Content-Encoding", "gzip");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            SourceHttp http = new SourceHttp("", 0);
            String body = http.get("http://127.0.0.1:" + server.getAddress().getPort() + "/", null,
                    Duration.ofSeconds(10));
            assertTrue(body.contains("压缩过的页面"), "gzip 响应体没有解压: " + body);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void apiDelimitedChaptersAndLegacyMaccmsUrlWork() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api.php/Vod/get_list", ex -> {
            byte[] body = ("{\"code\":1,\"msg\":\"获取成功\",\"info\":{\"rows\":["
                    + "{\"vod_id\":27179,\"vod_name\":\"FX战士久留美\"}]}}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/api.php/Vod/get_detail", ex -> {
            byte[] body = ("{\"code\":1,\"msg\":\"获取成功\",\"info\":{\"vod_id\":27179,"
                    + "\"vod_play_from\":\"cht$$$chs\","
                    + "\"vod_play_url\":\"01$https:\\/\\/cdn.example.com\\/cht\\/01.m3u8#02$https:\\/\\/cdn.example.com\\/cht\\/02.m3u8"
                    + "$$$01$https:\\/\\/cdn.example.com\\/chs\\/01.m3u8\"}}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            String root = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            SourceRule rule = new SourceRule();
            rule.setName("GiriGiri");
            rule.setBaseUrl(root);
            rule.setSearchMode("api");
            rule.setChapterMode("api");
            rule.setSearchApiCfg("url=" + root + "api.php/Vod/get_list?vod_name=@keyword&offset=0&limit=24\n"
                    + "listKey=rows\nnameField=vod_name\nurlField=vod_id\nurlPrefix=vod/");
            rule.setChapterApiCfg("url=" + root + "api.php/Vod/get_detail?vod_id={id}\n"
                    + "format=delimited\nobjectKey=info\nfromField=vod_play_from\nurlField=vod_play_url");

            SourceHttp http = new SourceHttp("", 0);
            SourceEngine engine = new SourceEngine(http, new Maccms(http));

            List<SourceSearchItem> items = engine.search(rule, "久留美");
            assertEquals(1, items.size());
            assertEquals("FX战士久留美", items.get(0).getName());
            assertEquals(root + "vod/27179", items.get(0).getUrl());

            List<SourceRoad> roads = engine.chapters(rule, items.get(0).getUrl());
            assertEquals(2, roads.size());
            assertEquals("cht", roads.get(0).getName());
            assertEquals(2, roads.get(0).getUrls().size());
            assertEquals("https://cdn.example.com/cht/01.m3u8", roads.get(0).getUrls().get(0));
            assertEquals("chs", roads.get(1).getName());
            assertEquals("https://cdn.example.com/cht/01.m3u8",
                    engine.resolveDirect(rule, roads.get(0).getUrls().get(0)));

            // 历史播放记录里旧的 maccms://27179 也能无缝走新接口拿到分集
            List<SourceRoad> legacyRoads = engine.chapters(rule, "maccms://27179");
            assertEquals(2, legacyRoads.size());
            assertEquals("https://cdn.example.com/cht/01.m3u8", legacyRoads.get(0).getUrls().get(0));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void maccmsFiltersNonAnimeTypes() {
        assertTrue(Maccms.isAnimeType("日本动漫"));
        assertTrue(Maccms.isAnimeType("日韩动漫"));
        assertTrue(Maccms.isAnimeType("国产动漫"));
        assertTrue(Maccms.isAnimeType("动漫电影"));
        assertTrue(Maccms.isAnimeType("动画片"));
        assertTrue(Maccms.isAnimeType(null));
        assertFalse(Maccms.isAnimeType("短剧"));
        assertFalse(Maccms.isAnimeType("大陆综艺"));
        assertFalse(Maccms.isAnimeType("篮球"));
        assertFalse(Maccms.isAnimeType("动作片"));
        assertFalse(Maccms.isAnimeType("里番动漫"));
        assertFalse(Maccms.isAnimeType("AI漫剧"));
    }

    @Test
    void directLinkDecodesEncryptedPlayerAaaa() {
        String target = "https://cdn.example.com/2026/ep01/index.m3u8";
        String enc1 = "https%3A%2F%2Fcdn.example.com%2F2026%2Fep01%2Findex.m3u8";
        String enc2 = java.util.Base64.getEncoder().encodeToString(enc1.getBytes(StandardCharsets.UTF_8));
        assertEquals(target, DirectLink.find(
                "<script>var player_aaaa={\"encrypt\":1,\"url\":\"" + enc1 + "\"};</script>",
                "https://site.com/play/1", null));
        assertEquals(target, DirectLink.find(
                "<script>var player_aaaa={\"encrypt\":2,\"url\":\"" + enc2 + "\"};</script>",
                "https://site.com/play/1", null));
    }

    @Test
    void searchFallbackGeneratesCleanCoreKeywords() {
        assertEquals(List.of("赛博朋克：边缘行者", "边缘行者"),
                SourceEngine.fallbackKeywords("赛博朋克：边缘行者 2"));
        assertEquals(List.of("冰之城墙"),
                SourceEngine.fallbackKeywords("冰之城墙 第二季"));
        assertEquals(List.of("世界最强的魔女", "世界最强魔女"),
                SourceEngine.fallbackKeywords("世界最强的魔女，就此开始"));
    }

    @Test
    void signerRejectsTamperedTarget() {
        SourceSigner signer = new SourceSigner("unit-test-secret");
        String path = signer.proxyPath(7L, "https://cdn.example.com/a.m3u8");
        String sig = path.substring(path.indexOf("&s=") + 3);
        assertTrue(signer.verify(7L, "https://cdn.example.com/a.m3u8", sig));
        assertFalse(signer.verify(7L, "https://cdn.example.com/b.m3u8", sig));
        assertFalse(signer.verify(8L, "https://cdn.example.com/a.m3u8", sig));
        assertNotNull(signer.decodeTarget("https%3A%2F%2Fcdn.example.com%2Fa.m3u8"));
    }
}
