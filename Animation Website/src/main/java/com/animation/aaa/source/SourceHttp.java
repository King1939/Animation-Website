package com.animation.aaa.source;

import com.animation.aaa.model.SourceRule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * 视频源抓取用的 HTTP 客户端：统一处理超时、重定向、UA、Referer、POST 表单与代理选路。
 * 代理策略与 Bangumi 抓取一致：anime.source.proxy-host/port 优先，未配置则读系统代理
 * （Clash 的系统代理开关），代理端口拒绝连接时自动降级直连，60 秒后再切回。
 * 为什么不按请求设代理：JDK HttpClient 的代理在 build 时固定，所以按线路缓存实例。
 * 方法：
 *   get：GET 页面/接口，返回响应体文本
 *   postForm：POST 表单（部分站点搜索必须 POST）
 *   stream：以流方式请求（视频转发用，不把整段读进内存）
 *   encode：关键词 UTF-8 URL 编码
 *   applyCustomHeaders：把规则里的 api_headers 逐行设进去（自定义头/鉴权 token）
 */
@Slf4j
@Component
public class SourceHttp {

    private static final String DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0.0.0 Safari/537.36";
    /** 代理拒绝连接后的直连冷却时间 */
    private static final long PROXY_COOLDOWN_MS = 60_000;
    /** URL 里允许裸出现的标点（'%' 保留，否则已经转义好的地址会被二次转义） */
    private static final String SAFE_URL_CHARS = "-._~:/?#[]@!$&'()*+,;=%";

    private final String proxyHost;
    private final int proxyPort;

    private volatile HttpClient client;
    private volatile String routeDesc = "";
    private volatile long directUntil = 0;

    public SourceHttp(@Value("${anime.source.proxy-host:${anime.http.proxy-host:}}") String proxyHost,
                      @Value("${anime.source.proxy-port:${anime.http.proxy-port:0}}") int proxyPort) {
        this.proxyHost = proxyHost == null ? "" : proxyHost.trim();
        this.proxyPort = proxyPort;
    }

    /** GET 请求，失败抛 RuntimeException（由引擎捕获并记健康度）。 */
    public String get(String url, SourceRule rule, Duration timeout) {
        return request(buildGet(url, rule, timeout), url);
    }

    /** POST 表单请求（Content-Type: application/x-www-form-urlencoded）。 */
    public String postForm(String url, String formBody, SourceRule rule, Duration timeout) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(toUri(url))
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formBody == null ? "" : formBody,
                        StandardCharsets.UTF_8));
        applyHeaders(builder, rule);
        return request(builder, url);
    }

    /** 流式请求：视频转发用，调用方负责关闭响应体。 */
    public HttpResponse<InputStream> stream(HttpRequest.Builder builder) throws IOException, InterruptedException {
        return client().send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    /** 关键词做 UTF-8 URL 编码（搜索模板里替换 @keyword 用）。 */
    public static String encode(String keyword) {
        return URLEncoder.encode(keyword == null ? "" : keyword, StandardCharsets.UTF_8);
    }

    /* ==================== 请求与选路 ==================== */

    /** 构造带公共头的 GET 请求（视频转发也复用它）。 */
    public HttpRequest.Builder buildGet(String url, SourceRule rule, Duration timeout) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(toUri(url)).timeout(timeout).GET();
        applyHeaders(builder, rule);
        return builder;
    }

    /**
     * 把规则里的附加请求头逐行设进去（key: value 或 key=value 均可，# 开头为注释）。
     * 现代 SPA 站常见要求 X-App-Name / X-App-Version 之类的自定义头，没带就直接 404/401，
     * 这类站的接口地址往往正常，失败原因全在头上。
     */
    public static void applyCustomHeaders(HttpRequest.Builder builder, SourceRule rule) {
        if (rule == null || !notBlank(rule.getApiHeaders())) {
            return;
        }
        for (String line : rule.getApiHeaders().split("[\\r\\n;]")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            int sep = s.indexOf(':');
            if (sep <= 0) {
                sep = s.indexOf('=');
            }
            if (sep <= 0 || sep >= s.length() - 1) {
                continue;
            }
            String key = s.substring(0, sep).trim();
            String value = s.substring(sep + 1).trim();
            if (key.isEmpty() || value.isEmpty()) {
                continue;
            }
            try {
                // 用 setHeader 而不是 header：允许规则覆盖默认的 UA/Referer
                builder.setHeader(key, value);
            } catch (IllegalArgumentException e) {
                log.debug("规则 {} 的请求头 {} 不被允许，已跳过", rule.getName(), key);
            }
        }
    }

    /**
     * 字符串地址 → URI。URI.create 对空格和中文会直接报 Illegal character，
     * 而规则里的接口地址常是从浏览器复制来的（带空格、带中文），所以失败时先转义再试。
     */
    public static URI toUri(String url) {
        try {
            return URI.create(url);
        } catch (IllegalArgumentException e) {
            return URI.create(escapeIllegal(url));
        }
    }

    /** 把 URL 中不允许裸出现的字符（空格、中文、竖线等）按 UTF-8 转成 %XX，已转义的部分保持原样。 */
    public static String escapeIllegal(String url) {
        StringBuilder sb = new StringBuilder(url.length() + 32);
        for (byte b : url.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if (b > 0 && (Character.isLetterOrDigit(c) || SAFE_URL_CHARS.indexOf(c) >= 0)) {
                sb.append(c);
            } else {
                sb.append('%').append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xF, 16)))
                        .append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
            }
        }
        return sb.toString();
    }

    private String request(HttpRequest.Builder builder, String url) {
        try {
            return sendText(builder, url);
        } catch (RuntimeException e) {
            // 代理工具没开 / 端口不通：切直连再来一次，之后的请求也先直连
            if (switchToDirect(e)) {
                return sendText(builder, url);
            }
            throw e;
        }
    }

    /**
     * 发请求并读成文本。有些 nginx 开了 gzip_static，不看 Accept-Encoding 就直接回压缩体，
     * ofString 会拿到一堆乱码（解析结果全空），所以这里按响应头手动解压一次。
     */
    private String sendText(HttpRequest.Builder builder, String url) {
        try {
            HttpResponse<InputStream> resp = client().send(builder.build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream raw = resp.body()) {
                if (resp.statusCode() < 200 || resp.statusCode() >= 400) {
                    throw new IllegalStateException("HTTP " + resp.statusCode() + " @ " + url);
                }
                return new String(decompress(raw, resp).readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("请求被中断: " + url, e);
        } catch (Exception e) {
            if (e instanceof IllegalStateException ise) {
                throw ise;
            }
            throw new IllegalStateException("请求失败: " + url + " (" + e.getMessage() + ")", e);
        }
    }

    /** 按 Content-Encoding 包一层解压流；未压缩时原样返回（关闭外层即关闭内层）。 */
    private static InputStream decompress(InputStream in, HttpResponse<?> resp) throws IOException {
        String enc = resp.headers().firstValue("Content-Encoding").orElse("").toLowerCase(Locale.ROOT);
        if (enc.contains("gzip")) {
            return new GZIPInputStream(in);
        }
        if (enc.contains("deflate")) {
            return new InflaterInputStream(in);
        }
        return in;
    }

    private void applyHeaders(HttpRequest.Builder builder, SourceRule rule) {
        String ua = rule != null && notBlank(rule.getUserAgent()) ? rule.getUserAgent() : DEFAULT_UA;
        builder.header("User-Agent", ua);
        builder.header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");
        builder.header("Accept-Language", "zh-CN,zh;q=0.9");
        String referer = rule != null
                ? (notBlank(rule.getReferer()) ? rule.getReferer() : rule.getBaseUrl())
                : null;
        if (notBlank(referer)) {
            builder.header("Referer", referer);
        }
        applyCustomHeaders(builder, rule);
    }

    /** 选路变化时才重建客户端（正常请求无额外开销）。 */
    private synchronized HttpClient client() {
        Proxy proxy = chooseProxy();
        String desc = proxy.type() == Proxy.Type.DIRECT ? "直连" : String.valueOf(proxy.address());
        if (client == null || !desc.equals(routeDesc)) {
            client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .proxy(new FixedProxySelector(proxy))
                    .build();
            routeDesc = desc;
            log.info("视频源抓取线路：{}", desc);
        }
        return client;
    }

    /** 选路：显式配置优先 → 系统代理 → 直连；冷却期内强制直连。 */
    private Proxy chooseProxy() {
        if (System.currentTimeMillis() < directUntil) {
            return Proxy.NO_PROXY;
        }
        if (!proxyHost.isBlank() && proxyPort > 0) {
            return new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxyHost, proxyPort));
        }
        try {
            for (Proxy p : ProxySelector.getDefault().select(URI.create("https://example.com"))) {
                if (p.type() == Proxy.Type.HTTP || p.type() == Proxy.Type.SOCKS) {
                    return p;
                }
            }
        } catch (Exception e) {
            log.debug("读取系统代理失败: {}", e.getMessage());
        }
        return Proxy.NO_PROXY;
    }

    /** 代理连不上时切直连并进入冷却期，返回是否发生了切换。 */
    private synchronized boolean switchToDirect(Throwable e) {
        if ("直连".equals(routeDesc) || !isConnectRefused(e)) {
            return false;
        }
        String failed = routeDesc;
        directUntil = System.currentTimeMillis() + PROXY_COOLDOWN_MS;
        routeDesc = "";
        log.warn("代理 {} 连接失败，先走直连（{} 秒后重试代理）", failed, PROXY_COOLDOWN_MS / 1000);
        return true;
    }

    private static boolean isConnectRefused(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String msg = t.getMessage();
            if (msg != null) {
                String s = msg.toLowerCase(Locale.ROOT);
                if (s.contains("connection refused") || s.contains("connect failed")
                        || s.contains("getsockopt")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** 固定代理的 ProxySelector：JDK HttpClient 只接受 Selector，这里直接返回预选结果。 */
    private static final class FixedProxySelector extends ProxySelector {

        private final Proxy proxy;

        private FixedProxySelector(Proxy proxy) {
            this.proxy = proxy;
        }

        @Override
        public java.util.List<Proxy> select(URI uri) {
            return java.util.List.of(proxy);
        }

        @Override
        public void connectFailed(URI uri, java.net.SocketAddress sa, IOException ioe) {
            log.debug("代理连接失败 {}: {}", sa, ioe.getMessage());
        }
    }
}
