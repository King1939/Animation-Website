package com.animation.aaa.source;

import com.animation.aaa.mapper.SourceRuleMapper;
import com.animation.aaa.model.SourceRule;
import com.animation.aaa.utils.JwtUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全链路集成测试：真起一个 Web 容器，用本地 mock 站点跑通
 * 「搜索 → 分集 → 解析直链 → 签名代理 → m3u8 改写」。
 * 不访问任何第三方站点；测试结束会删掉临时插入的规则。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // 这个测试访问的是自己刚起的容器，不能走 anime.http 的出站代理：
        // 开着 Clash 时它会把 localhost 的请求一起代理走，表现为 502 / 搜索为空
        properties = {"anime.http.proxy-host=", "anime.http.proxy-port=0"})
class SourceFlowIntegrationTest {

    private static final Pattern PROXY_URL = Pattern.compile("\"proxyUrl\":\"([^\"]+)\"");

    @LocalServerPort
    private int port;

    @Autowired
    private SourceRuleMapper ruleMapper;

    private final HttpClient client = HttpClient.newHttpClient();
    private String token;
    private Long ruleId;

    @BeforeEach
    void setUp() {
        token = JwtUtils.generateToken("integration-test");
        SourceRule rule = new SourceRule();
        rule.setName("Mock演练源（自动测试，请勿使用）");
        rule.setBaseUrl(base() + "/mock/");
        rule.setSearchUrl("search.html?wd=@keyword");
        rule.setUsePost(0);
        rule.setSearchMode("xpath");
        rule.setChapterMode("xpath");
        rule.setSearchList("//div[@class='list']/div[@class='item']");
        rule.setSearchName("./a/h3");
        rule.setSearchResult("./a/@href");
        rule.setChapterRoads("//div[@class='road']||./h3");
        rule.setChapterResult("./a");
        rule.setWeight(0);
        rule.setEnabled(1);
        ruleMapper.insert(rule);
        ruleId = rule.getId();
    }

    @AfterEach
    void tearDown() {
        if (ruleId != null) {
            ruleMapper.deleteById(ruleId);
        }
    }

    @Test
    void searchChaptersPlayAndProxy() throws Exception {
        // 1. 搜索：带 ruleId 只问这一条规则（前端逐页懒加载就是这个用法），
        //    不去问库里其它真实站点，测试才是封闭的
        String search = get("/api/source/search?ruleId=" + ruleId + "&keyword=" + enc("示例"), true);
        assertTrue(search.contains("\"code\":0"), search);
        assertTrue(search.contains("示例番剧 第一季"), search);
        assertTrue(search.contains("Mock演练源"), search);

        // 2. 分集：两条线路，线路名来自 h3
        String chapters = get("/api/source/chapters?ruleId=" + ruleId
                + "&url=" + enc(base() + "/mock/detail.html"), true);
        assertTrue(chapters.contains("线路一"), chapters);
        assertTrue(chapters.contains("线路二"), chapters);
        assertTrue(chapters.contains("第01集"), chapters);

        // 3. 播放：从播放页里抽到 m3u8 直链，并给出带签名的代理地址
        String play = get("/api/source/play?ruleId=" + ruleId
                + "&url=" + enc(base() + "/mock/ep1.html"), true);
        assertTrue(play.contains("\"format\":\"m3u8\""), play);
        assertTrue(play.contains("\"proxyUrl\":\"/api/source/proxy?r=" + ruleId), play);

        // 4. 代理：直链本身是 m3u8 时会原样返回，再用它的签名地址去拉本地演练播放列表
        String localPlay = get("/api/source/play?ruleId=" + ruleId
                + "&url=" + enc(base() + "/mock/hls/demo.m3u8"), true);
        String proxyUrl = match(PROXY_URL, localPlay);
        String playlist = get(proxyUrl, false);
        assertTrue(playlist.startsWith("#EXTM3U"), playlist);
        // 分片、密钥 URI 都被改写成本代理地址
        assertTrue(playlist.contains("URI=\"/api/source/proxy?r="), playlist);
        assertTrue(playlist.contains("/api/source/proxy?r=" + ruleId), playlist);
        assertTrue(playlist.contains("seg2.ts"), "相对与绝对路径分片都要改写");
    }

    /**
     * 上游漏写 #EXT-X-ENDLIST 时，hls.js 会把这一集当直播：反复重拉列表、一直追新的分片，
     * 播完了下载也停不下来。代理改写时要把列表收口成点播。
     */
    @Test
    void proxyClosesOpenEndedPlaylist() throws Exception {
        String play = get("/api/source/play?ruleId=" + ruleId
                + "&url=" + enc(base() + "/mock/hls/open.m3u8"), true);
        String playlist = get(match(PROXY_URL, play), false);

        assertTrue(playlist.startsWith("#EXTM3U"), playlist);
        assertTrue(playlist.contains("#EXT-X-ENDLIST"), playlist);
        // 分片仍然要改写成代理地址，补 ENDLIST 不能把原有改写弄丢
        assertTrue(playlist.contains("/api/source/proxy?r=" + ruleId), playlist);
    }

    @Test
    void downloadMergesPlaylistSegments() throws Exception {
        // 明文播放列表（两个分片，一相对一绝对）：下载接口要把两片按顺序拼成一个 .ts
        String play = get("/api/source/play?ruleId=" + ruleId
                + "&url=" + enc(base() + "/mock/hls/plain.m3u8"), true);
        String proxyUrl = match(PROXY_URL, play);
        String downloadUrl = base() + proxyUrl.replace("/api/source/proxy?", "/api/source/download?")
                + "&name=" + enc("测试番剧 第01集");

        HttpResponse<byte[]> resp = client.send(HttpRequest.newBuilder(URI.create(downloadUrl)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, resp.statusCode());
        assertEquals("SEG-ONE\nSEG-TWO", new String(resp.body(), StandardCharsets.UTF_8).trim());
        // 没有 EXT-X-MAP 的 TS 拼接，给 video/mp2t + .ts 扩展名
        assertTrue(resp.headers().firstValue("content-type").orElse("").contains("video/mp2t"));
        assertTrue(resp.headers().firstValue("content-disposition").orElse("").endsWith(".ts"));
    }

    /** 加密播放列表：KEY 没写 IV 时按 media sequence 推导，解不开就只能拿到一堆密文。 */
    @Test
    void downloadDecryptsAes128Segments() throws Exception {
        String play = get("/api/source/play?ruleId=" + ruleId
                + "&url=" + enc(base() + "/mock/hls/secure.m3u8"), true);
        String proxyUrl = match(PROXY_URL, play);
        String downloadUrl = base() + proxyUrl.replace("/api/source/proxy?", "/api/source/download?")
                + "&name=" + enc("加密测试");

        HttpResponse<byte[]> resp = client.send(HttpRequest.newBuilder(URI.create(downloadUrl)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, resp.statusCode());
        assertEquals("ENC-A\nENC-B", new String(resp.body(), StandardCharsets.UTF_8).trim());
    }

    /** 前端画源切换按钮的数据源：只给 id + 名字，不能把站点的解析配置与鉴权头带出去。 */
    @Test
    void enabledRulesExposeOnlyIdAndName() throws Exception {
        String json = get("/api/source/rules/enabled", true);
        assertTrue(json.contains("Mock演练源"), json);
        assertTrue(json.contains("\"id\":" + ruleId), json);
        assertFalse(json.contains("search_list"), json);
        assertFalse(json.contains("apiHeaders"), json);
    }

    @Test
    void proxyRejectsForgedSignature() throws Exception {
        HttpResponse<String> resp = client.send(HttpRequest.newBuilder(
                        URI.create(base() + "/api/source/proxy?r=" + ruleId
                                + "&u=" + enc("http://localhost:" + port + "/mock/hls/demo.m3u8")
                                + "&s=deadbeef"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, resp.statusCode());
    }

    private String get(String path, boolean withToken) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path)).GET();
        if (withToken) {
            builder.header("token", token);
        }
        HttpResponse<String> resp = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, resp.statusCode(), resp.body());
        return resp.body();
    }

    private String match(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        assertTrue(m.find(), "响应里没有 proxyUrl: " + text);
        return m.group(1);
    }

    private String base() {
        return "http://localhost:" + port;
    }

    private String enc(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }
}
